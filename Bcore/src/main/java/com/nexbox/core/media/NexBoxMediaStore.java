package com.nexbox.core.media;

import com.nexbox.core.utils.OperationLog;

import android.content.ContentValues;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.MatrixCursor;
import android.database.SQLException;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.os.ParcelFileDescriptor;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.nexbox.core.core.env.BEnvironment;
import com.nexbox.core.utils.BzFileUtils;
import com.nexbox.core.utils.Slog;

public final class NexBoxMediaStore {
    private static final String TAG = "NexBoxMediaStore";
    private static final String DATABASE_NAME = "media-index.db";
    private static final int DATABASE_VERSION = 3;
    private static final int SHARED_USER_ID = NexBoxMediaContract.SHARED_USER_ID;

    private static final Object DB_LOCK = new Object();
    private static SQLiteDatabase sDatabase;
    private static int sLockDepth;
    private static boolean sLegacyImported;
    private static Handler sWriterHandler;

    private NexBoxMediaStore() {
    }

    public static void removeUser(int userId) {
        // BUserManagerService calls this BEFORE removing the old external user tree.
        // A failed copy aborts that cleanup instead of losing the only copy of old photos.
        withStoreLockUnchecked(() -> {
            migrateLegacyMediaLocked(getDatabaseLocked(), userId);
            return null;
        });
    }

    public static File getSharedMediaRoot() {
        return new File(BEnvironment.getVirtualRoot(), "shared-media");
    }

    public static File getImagesRoot(int userId) {
        return new File(getSharedMediaRoot(), NexBoxMediaContract.ROOT_IMAGES);
    }

    public static File getVideosRoot(int userId) {
        return new File(getSharedMediaRoot(), NexBoxMediaContract.ROOT_VIDEOS);
    }

    public static File getDownloadsRoot() {
        return new File(getSharedMediaRoot(), NexBoxMediaContract.ROOT_DOWNLOADS);
    }

    /** Preserve legacy user files before enabling shared filesystem aliases. */
    public static void prepareSharedStorage() {
        withStoreLockUnchecked(() -> {
            prepareSharedStoreLocked();
            return null;
        });
    }

    public static List<NexBoxMediaEntry> listMediaEntries(int userId) {
        return loadMediaEntries(false);
    }

    /** Explicit reconciliation and its list result share one filesystem snapshot and store lock. */
    public static List<NexBoxMediaEntry> refreshMediaEntries(int userId) {
        return loadMediaEntries(true);
    }

    private static List<NexBoxMediaEntry> loadMediaEntries(boolean force) {
        return withStoreLockUnchecked(() -> {
            prepareSharedStoreLocked();
            SQLiteDatabase database = getDatabaseLocked();
            for (File root : getScanRoots()) reconcileRootLocked(database, root, force);
            return queryEntriesLocked(database,
                    NexBoxMediaContract.COL_USER_ID + "=? AND " + NexBoxMediaContract.COL_MEDIA_TYPE
                            + " IN (" + MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE + ","
                            + MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO + ")",
                    new String[]{String.valueOf(SHARED_USER_ID)},
                    NexBoxMediaContract.COL_DATE_MODIFIED + " DESC, " + NexBoxMediaContract.COL_ID + " DESC");
        });
    }

    public static NexBoxMediaEntry getEntry(int userId, long id) {
        if (id <= 0) return null;
        return withStoreLockUnchecked(() -> {
            prepareSharedStoreLocked();
            SQLiteDatabase database = getDatabaseLocked();
            NexBoxMediaEntry entry = getIndexedEntryLocked(database, id);
            if (entry == null) return null;
            File file = requireSharedFile(new File(entry.getFilePath()));
            if (!file.isFile() || !file.getPath().equals(entry.getCanonicalPath())) {
                database.delete(NexBoxMediaContract.TABLE_MEDIA, NexBoxMediaContract.COL_ID + "=?",
                        new String[]{String.valueOf(id)});
                refreshStoredState(SHARED_USER_ID, entry.getMediaType());
                return null;
            }
            SharedMediaSnapshot.FileState state = SharedMediaSnapshot.FileState.capture(file, entry.getMediaType());
            if (state.matches(entry)) return entry;
            NexBoxMediaEntry updated = upsertFileSnapshotLocked(database, SHARED_USER_ID, state,
                    entry.getMimeType(), null, entry, null, 0L);
            refreshStoredState(SHARED_USER_ID, entry.getMediaType());
            return updated;
        });
    }

    private static NexBoxMediaEntry getIndexedEntryLocked(SQLiteDatabase database, long id) {
        List<NexBoxMediaEntry> entries = queryEntriesLocked(database,
                NexBoxMediaContract.COL_USER_ID + "=? AND " + NexBoxMediaContract.COL_ID + "=?",
                new String[]{String.valueOf(SHARED_USER_ID), String.valueOf(id)}, null);
        return entries.isEmpty() ? null : entries.get(0);
    }

    public static NexBoxMediaEntry importMedia(Context context, int userId, Uri sourceUri, String mimeHint) throws IOException {
        return importMedia(context, userId, sourceUri, mimeHint, null);
    }

    public static NexBoxMediaEntry importMedia(Context context, int userId, Uri sourceUri, String mimeHint,
                                               CancellationSignal cancellation) throws IOException {
        return OperationLog.call(TAG, "importMedia", "library=shared source=content-provider", () -> {
            if (sourceUri == null) {
                throw new IOException("Missing source URI");
            }
            SharedMediaImportStage.checkCancelled(cancellation);
            String resolvedMime = context.getContentResolver().getType(sourceUri);
            if (TextUtils.isEmpty(resolvedMime)) {
                resolvedMime = mimeHint;
            }
            SourceMetadata source = querySourceMetadata(context, sourceUri, cancellation);
            String displayName = source.displayName;
            if (TextUtils.isEmpty(displayName)) {
                displayName = "shared_" + System.currentTimeMillis();
            }
            if (TextUtils.isEmpty(resolvedMime)) {
                resolvedMime = guessMimeFromName(displayName);
            }
            int mediaType = NexBoxMediaContract.mediaTypeForMime(resolvedMime);
            if (mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_NONE) {
                throw new IOException("Only images and videos are supported");
            }

            File requestedDirectory = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    ? getVideosRoot(userId)
                    : getImagesRoot(userId);
            String safeName = buildSafeDisplayName(displayName, resolvedMime, mediaType);
            SharedMediaImportStage pending = withStoreLock(() -> {
                prepareSharedStoreLocked();
                SharedMediaImportStage.checkCancelled(cancellation);
                return SharedMediaImportStage.create(getSharedMediaRoot(), requestedDirectory);
            });
            try (SharedMediaImportStage staged = pending) {
                // Neither an external provider nor a decoder runs while another media operation waits for the store lock.
                try (AssetFileDescriptor descriptor = context.getContentResolver()
                        .openAssetFileDescriptor(sourceUri, "r", cancellation)) {
                    if (descriptor == null) throw new IOException("Unable to open source URI");
                    try (InputStream input = descriptor.createInputStream()) {
                        staged.copyFrom(input, cancellation);
                    }
                }
                MediaMetadata metadata = readMetadata(staged.getFile(), mediaType, resolvedMime);
                SharedMediaImportStage.checkCancelled(cancellation);
                NexBoxMediaEntry entry = withStoreLock(() -> {
                    prepareSharedStoreLocked();
                    SharedMediaImportStage.checkCancelled(cancellation);
                    staged.verifyReady();
                    File target = requireSharedFile(uniqueFile(staged.getFile().getParentFile(), safeName));
                    SQLiteDatabase database = getDatabaseLocked();
                    boolean published = false;
                    try {
                        NexBoxMediaEntry imported;
                        database.beginTransaction();
                        try {
                            staged.publish(target);
                            published = true;
                            SharedMediaImportStage.checkCancelled(cancellation);
                            imported = upsertFileSnapshotLocked(database, SHARED_USER_ID,
                                    SharedMediaSnapshot.FileState.capture(target, mediaType), metadata.mimeType,
                                    NexBoxMediaOwner.host(com.nexbox.core.NexBoxCore.getHostPkg()), null,
                                    metadata, source.dateTaken);
                            refreshStoredState(SHARED_USER_ID, mediaType);
                            SharedMediaImportStage.checkCancelled(cancellation);
                            database.setTransactionSuccessful();
                        } finally {
                            database.endTransaction();
                        }
                        return imported;
                    } catch (IOException | RuntimeException | Error failure) {
                        if (published) {
                            try { staged.rollbackPublished(target); }
                            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                        }
                        throw failure;
                    }
                });
                notifyChanged();
                return entry;
            }
        });
    }

    public static void rescanUser(int userId) {
        OperationLog.call(TAG, "rescanMedia", "library=shared", () -> withStoreLockUnchecked(() -> {
            prepareSharedStoreLocked();
            SQLiteDatabase database = getDatabaseLocked();
            for (File root : getScanRoots()) reconcileRootLocked(database, root, true);
            return null;
        }));
    }

    public static Cursor query(int userId, Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        int mediaType = resolveMediaType(uri);
        long id = NexBoxMediaContract.getIdFromUri(uri);
        if (id > 0) getEntry(userId, id);
        else ensureFresh(userId, mediaType);
        synchronized (DB_LOCK) {
            SQLiteDatabase database = getDatabaseLocked();
            String finalSelection = buildSelection(uri, userId, mediaType, selection);
            String[] finalSelectionArgs = buildSelectionArgs(uri, userId, selectionArgs);
            String orderBy = TextUtils.isEmpty(sortOrder)
                    ? NexBoxMediaContract.COL_DATE_MODIFIED + " DESC, " + NexBoxMediaContract.COL_ID + " DESC"
                    : sortOrder;
            try {
                return database.query(
                        NexBoxMediaContract.TABLE_MEDIA,
                        normalizeProjection(projection),
                        finalSelection,
                        finalSelectionArgs,
                        null,
                        null,
                        orderBy
                );
            } catch (Throwable firstError) {
                Slog.w(TAG, "Media query fallback for projection/selection: " + firstError.getMessage(), firstError);
                try {
                    List<NexBoxMediaEntry> entries = queryEntriesLocked(database, finalSelection, finalSelectionArgs, null);
                    return buildCompatCursor(projection, entries);
                } catch (Throwable secondError) {
                    Slog.w(TAG, "Media query broad fallback: " + secondError.getMessage(), secondError);
                    String broadSelection = buildSelection(uri, userId, mediaType, null);
                    List<NexBoxMediaEntry> entries = queryEntriesLocked(database, broadSelection, null, null);
                    return buildCompatCursor(projection, entries);
                }
            }
        }
    }

    private static String[] normalizeProjection(String[] projection) {
        if (projection == null || projection.length == 0) {
            return null;
        }
        ArrayList<String> supported = new ArrayList<>();
        for (String column : projection) {
            if (isStoredColumn(column)) {
                supported.add(column);
            }
        }
        if (supported.size() == projection.length) {
            return projection;
        }
        return null;
    }

    private static boolean isStoredColumn(String column) {
        if (TextUtils.isEmpty(column)) {
            return false;
        }
        return NexBoxMediaContract.COL_ID.equals(column)
                || NexBoxMediaContract.COL_USER_ID.equals(column)
                || NexBoxMediaContract.COL_MEDIA_TYPE.equals(column)
                || NexBoxMediaContract.COL_DISPLAY_NAME.equals(column)
                || NexBoxMediaContract.COL_TITLE.equals(column)
                || NexBoxMediaContract.COL_MIME_TYPE.equals(column)
                || NexBoxMediaContract.COL_SIZE.equals(column)
                || NexBoxMediaContract.COL_DATE_ADDED.equals(column)
                || NexBoxMediaContract.COL_DATE_MODIFIED.equals(column)
                || NexBoxMediaContract.COL_DATE_TAKEN.equals(column)
                || NexBoxMediaContract.COL_RELATIVE_PATH.equals(column)
                || NexBoxMediaContract.COL_BUCKET_DISPLAY_NAME.equals(column)
                || NexBoxMediaContract.COL_BUCKET_ID.equals(column)
                || NexBoxMediaContract.COL_WIDTH.equals(column)
                || NexBoxMediaContract.COL_HEIGHT.equals(column)
                || NexBoxMediaContract.COL_DURATION.equals(column)
                || NexBoxMediaContract.COL_IS_PENDING.equals(column)
                || NexBoxMediaContract.COL_DATA.equals(column)
                || NexBoxMediaContract.COL_CANONICAL_PATH.equals(column)
                || NexBoxMediaContract.COL_ROOT_PATH.equals(column)
                || NexBoxMediaContract.COL_OWNER_PACKAGE_NAME.equals(column)
                || NexBoxMediaContract.COL_OWNER_USER_ID.equals(column)
                || NexBoxMediaContract.COL_OWNER_USER_GENERATION.equals(column);
    }

    private static Cursor buildCompatCursor(String[] projection, List<NexBoxMediaEntry> entries) {
        String[] columns = projection != null && projection.length > 0 ? projection : defaultProjection();
        MatrixCursor cursor = new MatrixCursor(columns);
        if (entries == null) {
            return cursor;
        }
        for (NexBoxMediaEntry entry : entries) {
            Object[] row = new Object[columns.length];
            for (int i = 0; i < columns.length; i++) {
                row[i] = valueForColumn(entry, columns[i]);
            }
            cursor.addRow(row);
        }
        return cursor;
    }

    private static String[] defaultProjection() {
        return new String[]{
                NexBoxMediaContract.COL_ID,
                NexBoxMediaContract.COL_MEDIA_TYPE,
                NexBoxMediaContract.COL_DISPLAY_NAME,
                NexBoxMediaContract.COL_MIME_TYPE,
                NexBoxMediaContract.COL_SIZE,
                NexBoxMediaContract.COL_DATE_MODIFIED,
                NexBoxMediaContract.COL_DATA,
                NexBoxMediaContract.COL_OWNER_PACKAGE_NAME
        };
    }

    private static Object valueForColumn(NexBoxMediaEntry entry, String column) {
        if (entry == null || column == null) return null;
        switch (column) {
            case NexBoxMediaContract.COL_ID:
                return entry.getId();
            case NexBoxMediaContract.COL_USER_ID:
                return entry.getUserId();
            case NexBoxMediaContract.COL_MEDIA_TYPE:
                return entry.getMediaType();
            case NexBoxMediaContract.COL_DISPLAY_NAME:
                return entry.getDisplayName();
            case NexBoxMediaContract.COL_TITLE:
                return entry.getTitle();
            case NexBoxMediaContract.COL_MIME_TYPE:
                return entry.getMimeType();
            case NexBoxMediaContract.COL_SIZE:
                return entry.getSize();
            case NexBoxMediaContract.COL_DATE_ADDED:
                return entry.getDateAdded();
            case NexBoxMediaContract.COL_DATE_MODIFIED:
                return entry.getDateModified();
            case NexBoxMediaContract.COL_DATE_TAKEN:
                return entry.getDateTaken();
            case NexBoxMediaContract.COL_RELATIVE_PATH:
                return entry.getRelativePath();
            case NexBoxMediaContract.COL_BUCKET_DISPLAY_NAME:
                return entry.getBucketDisplayName();
            case NexBoxMediaContract.COL_BUCKET_ID:
                return entry.getBucketId();
            case NexBoxMediaContract.COL_WIDTH:
                return entry.getWidth();
            case NexBoxMediaContract.COL_HEIGHT:
                return entry.getHeight();
            case NexBoxMediaContract.COL_DURATION:
                return entry.getDuration();
            case NexBoxMediaContract.COL_IS_PENDING:
                return entry.getIsPending();
            case NexBoxMediaContract.COL_DATA:
                return entry.getFilePath();
            case NexBoxMediaContract.COL_CANONICAL_PATH:
                return entry.getCanonicalPath();
            case NexBoxMediaContract.COL_ROOT_PATH:
                return entry.getRootPath();
            case "orientation":
            case "is_favorite":
            case "is_trashed":
                return 0;
            case "volume_name":
                return NexBoxMediaContract.EXTERNAL_VOLUME;
            case NexBoxMediaContract.COL_OWNER_PACKAGE_NAME:
                return entry.getOwnerPackageName();
            case NexBoxMediaContract.COL_OWNER_USER_ID:
                return entry.getOwner() != null && entry.getOwner().isGuest() ? entry.getOwner().getUserId() : null;
            case NexBoxMediaContract.COL_OWNER_USER_GENERATION:
                return entry.getOwner() != null && entry.getOwner().isGuest() ? entry.getOwner().getUserGeneration() : null;
            default:
                return null;
        }
    }

    public static Uri insert(int userId, Uri uri, ContentValues values, NexBoxMediaOwner owner) throws IOException {
        if (owner == null) throw new IOException("Media creator could not be confirmed");
        return withStoreLock(() -> {
            prepareSharedStoreLocked();
            Uri inserted = insertLocked(SHARED_USER_ID, uri, values, owner);
            notifyChanged();
            return inserted;
        });
    }

    private static Uri insertLocked(int userId, Uri uri, ContentValues values, NexBoxMediaOwner owner) throws IOException {
        int mediaType = resolveMediaType(uri);
        if (NexBoxMediaContract.getIdFromUri(uri) > 0) throw new IllegalArgumentException("Insert requires a collection URI");
        ensureRoots(userId);

        String displayName = values.getAsString(NexBoxMediaContract.COL_DISPLAY_NAME);
        if (TextUtils.isEmpty(displayName)) {
            displayName = "file_" + System.currentTimeMillis();
        }
        String mimeType = values.getAsString(NexBoxMediaContract.COL_MIME_TYPE);
        if (TextUtils.isEmpty(mimeType)) {
            mimeType = guessMimeFromName(displayName);
        }
        if (TextUtils.isEmpty(mimeType)) {
            mimeType = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE ? "image/jpeg"
                    : mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO ? "video/mp4" : "application/octet-stream";
        }
        int actualType = NexBoxMediaContract.mediaTypeForMime(mimeType);
        if (mediaType != MediaStore.Files.FileColumns.MEDIA_TYPE_NONE && mediaType != actualType) {
            throw new IllegalArgumentException("MIME type does not match the media collection");
        }
        mediaType = actualType;
        String safeName = buildSafeDisplayName(displayName, mimeType, mediaType);
        String requestedPath = values.getAsString(NexBoxMediaContract.COL_RELATIVE_PATH);
        boolean downloads = NexBoxMediaContract.isDownloadsUri(uri);
        if (downloads && TextUtils.isEmpty(requestedPath)) requestedPath = NexBoxMediaContract.ROOT_DOWNLOADS;
        String relativePath = normalizeRelativePath(requestedPath, mediaType);
        if (downloads && !relativePath.startsWith(NexBoxMediaContract.ROOT_DOWNLOADS)) {
            throw new IllegalArgumentException("Downloads must stay inside the Download directory");
        }
        File targetDir = resolveTargetDir(userId, relativePath, mediaType);
        BzFileUtils.mkdirs(targetDir);
        File targetFile = requireSharedFile(uniqueFile(targetDir, safeName));
        if (!targetFile.exists() && !targetFile.createNewFile()) {
            throw new IOException("Failed to create media file");
        }

        long nowSeconds = System.currentTimeMillis() / 1000L;
        ContentValues rowValues = new ContentValues();
        rowValues.put(NexBoxMediaContract.COL_USER_ID, userId);
        rowValues.put(NexBoxMediaContract.COL_MEDIA_TYPE, mediaType);
        rowValues.put(NexBoxMediaContract.COL_DISPLAY_NAME, targetFile.getName());
        rowValues.put(NexBoxMediaContract.COL_TITLE, titleFromDisplayName(targetFile.getName()));
        rowValues.put(NexBoxMediaContract.COL_MIME_TYPE, mimeType);
        rowValues.put(NexBoxMediaContract.COL_SIZE, targetFile.length());
        rowValues.put(NexBoxMediaContract.COL_DATE_ADDED, values.getAsLong(NexBoxMediaContract.COL_DATE_ADDED) != null
                ? values.getAsLong(NexBoxMediaContract.COL_DATE_ADDED)
                : nowSeconds);
        rowValues.put(NexBoxMediaContract.COL_DATE_MODIFIED, values.getAsLong(NexBoxMediaContract.COL_DATE_MODIFIED) != null
                ? values.getAsLong(NexBoxMediaContract.COL_DATE_MODIFIED)
                : nowSeconds);
        rowValues.put(NexBoxMediaContract.COL_DATE_TAKEN, values.getAsLong(NexBoxMediaContract.COL_DATE_TAKEN) != null
                ? values.getAsLong(NexBoxMediaContract.COL_DATE_TAKEN)
                : targetFile.lastModified());
        rowValues.put(NexBoxMediaContract.COL_RELATIVE_PATH, relativePath);
        rowValues.put(NexBoxMediaContract.COL_BUCKET_DISPLAY_NAME, bucketDisplayName(relativePath));
        rowValues.put(NexBoxMediaContract.COL_BUCKET_ID, bucketId(relativePath));
        rowValues.put(NexBoxMediaContract.COL_WIDTH, values.getAsInteger(NexBoxMediaContract.COL_WIDTH) != null
                ? values.getAsInteger(NexBoxMediaContract.COL_WIDTH)
                : 0);
        rowValues.put(NexBoxMediaContract.COL_HEIGHT, values.getAsInteger(NexBoxMediaContract.COL_HEIGHT) != null
                ? values.getAsInteger(NexBoxMediaContract.COL_HEIGHT)
                : 0);
        rowValues.put(NexBoxMediaContract.COL_DURATION, values.getAsLong(NexBoxMediaContract.COL_DURATION) != null
                ? values.getAsLong(NexBoxMediaContract.COL_DURATION)
                : 0L);
        rowValues.put(NexBoxMediaContract.COL_IS_PENDING, values.getAsInteger(NexBoxMediaContract.COL_IS_PENDING) != null
                ? values.getAsInteger(NexBoxMediaContract.COL_IS_PENDING)
                : 0);
        rowValues.put(NexBoxMediaContract.COL_DATA, targetFile.getAbsolutePath());
        rowValues.put(NexBoxMediaContract.COL_CANONICAL_PATH, canonicalPath(targetFile));
        rowValues.put(NexBoxMediaContract.COL_ROOT_PATH, scanRootFor(targetFile).getAbsolutePath());
        // Only the provider's verified creator reaches this parameter. Caller ContentValues,
        // URI parameters, attribution package and filename never claim media ownership.
        putCreationOwner(rowValues, owner);

        synchronized (DB_LOCK) {
            SQLiteDatabase database = getDatabaseLocked();
            long rowId = database.insertOrThrow(NexBoxMediaContract.TABLE_MEDIA, null, rowValues);
            refreshStoredState(userId, mediaType);
            return Uri.withAppendedPath(NexBoxMediaContract.toPrivateUri(uri, userId), String.valueOf(rowId));
        }
    }

    public static int update(int userId, Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return withStoreLockUnchecked(() -> updateLocked(uri, values, selection, selectionArgs));
    }

    private static int updateLocked(Uri uri, ContentValues values, String selection, String[] selectionArgs) throws IOException {
        prepareSharedStoreLocked();
        int mediaType = resolveMediaType(uri);
        synchronized (DB_LOCK) {
            SQLiteDatabase database = getDatabaseLocked();
            String finalSelection = buildSelection(uri, SHARED_USER_ID, mediaType, selection);
            String[] finalSelectionArgs = buildSelectionArgs(uri, SHARED_USER_ID, selectionArgs);
            // Never let guest metadata rewrite owner provenance, _data, user_id, canonical_path or the row id.
            // Those fields otherwise turn a private media provider into an arbitrary file provider.
            ContentValues safeValues = new ContentValues();
            for (String key : new String[]{NexBoxMediaContract.COL_IS_PENDING,
                    NexBoxMediaContract.COL_DATE_TAKEN, NexBoxMediaContract.COL_TITLE}) {
                if (values.containsKey(key)) safeValues.put(key, values.getAsString(key));
            }
            if (safeValues.size() == 0) return 0;
            int updated = database.update(NexBoxMediaContract.TABLE_MEDIA, safeValues, finalSelection, finalSelectionArgs);
            if (updated > 0) {
                refreshStoredState(SHARED_USER_ID, mediaType);
                notifyChanged();
            }
            return updated;
        }
    }

    public static int delete(int userId, Uri uri, String selection, String[] selectionArgs) {
        return OperationLog.call(TAG, "deleteMedia", "library=shared", () -> withStoreLockUnchecked(() -> {
            prepareSharedStoreLocked();
            int mediaType = resolveMediaType(uri);
            synchronized (DB_LOCK) {
                SQLiteDatabase database = getDatabaseLocked();
                String finalSelection = buildSelection(uri, userId, mediaType, selection);
                String[] finalSelectionArgs = buildSelectionArgs(uri, userId, selectionArgs);
                List<NexBoxMediaEntry> entries = queryEntriesLocked(database, finalSelection, finalSelectionArgs, null);
                int deleted = 0;
                for (NexBoxMediaEntry entry : entries) {
                    File file = requireSharedFile(new File(entry.getFilePath()));
                    // Do not report success for an undeleted file or recurse into directories.
                    if (file.isDirectory() || (file.exists() && !file.delete())) continue;
                    deleted += database.delete(NexBoxMediaContract.TABLE_MEDIA,
                            NexBoxMediaContract.COL_ID + "=?", new String[]{String.valueOf(entry.getId())});
                }
                if (deleted > 0) {
                    refreshStoredState(SHARED_USER_ID, mediaType);
                    notifyChanged();
                }
                return deleted;
            }
        }));
    }

    public static ParcelFileDescriptor openFile(int userId, Uri uri, String mode) throws IOException {
        NexBoxMediaEntry entry = getEntryForUri(userId, uri);
        if (entry == null) {
            throw new IOException("Media entry not found");
        }
        File file = requireSharedFile(new File(entry.getFilePath()));
        if (!file.exists()) {
            throw new IOException("Media file is missing");
        }
        int flags = ParcelFileDescriptor.parseMode(mode);
        if ((flags & ParcelFileDescriptor.MODE_WRITE_ONLY) == 0) return ParcelFileDescriptor.open(file, flags);
        return ParcelFileDescriptor.open(file, flags, writerHandler(), error -> {
            if (error != null) Slog.w(TAG, "Media write closed with an error", error);
            try {
                withStoreLock(() -> {
                    if (file.isFile()) {
                        upsertFileLocked(getDatabaseLocked(), SHARED_USER_ID, file, entry.getMediaType(), entry.getMimeType());
                        refreshStoredState(SHARED_USER_ID, entry.getMediaType());
                        notifyChanged();
                    }
                    return null;
                });
            } catch (Exception failure) {
                Slog.e(TAG, "Could not index completed media write", failure);
            }
        });
    }

    public static String getType(int userId, Uri uri) {
        NexBoxMediaEntry entry = getEntryForUri(userId, uri);
        if (entry == null) {
            if (NexBoxMediaContract.getIdFromUri(uri) > 0) return null;
            if (NexBoxMediaContract.isDownloadsUri(uri)) return "vnd.android.cursor.dir/download";
            int mediaType = resolveMediaType(uri);
            if (mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE) {
                return "vnd.android.cursor.dir/image";
            }
            if (mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) {
                return "vnd.android.cursor.dir/video";
            }
            return "vnd.android.cursor.dir/file";
        }
        return entry.getMimeType();
    }

    private static NexBoxMediaEntry getEntryForUri(int userId, Uri uri) {
        int mediaType = resolveMediaType(uri);
        long id = NexBoxMediaContract.getIdFromUri(uri);
        if (id <= 0) return null;
        NexBoxMediaEntry entry = getEntry(userId, id);
        if (entry == null || (mediaType != MediaStore.Files.FileColumns.MEDIA_TYPE_NONE
                && entry.getMediaType() != mediaType)) return null;
        if (NexBoxMediaContract.isDownloadsUri(uri)
                && !getDownloadsRoot().getAbsolutePath().equals(entry.getRootPath())) return null;
        return entry;
    }

    private static void ensureFresh(int userId, int mediaType) {
        withStoreLockUnchecked(() -> {
            prepareSharedStoreLocked();
            SQLiteDatabase database = getDatabaseLocked();
            for (File root : getScanRoots()) reconcileRootLocked(database, root, false);
            return null;
        });
    }

    private static void reconcileRootLocked(SQLiteDatabase database, File root, boolean force) throws IOException {
        ensureRootExists(root);
        SharedMediaSnapshot snapshot = SharedMediaSnapshot.capture(root, isDownloadsRoot(root));
        RootState currentState = new RootState(snapshot.getRootLastModified(), snapshot.getFiles().size(),
                snapshot.getFingerprint());
        if (!force && currentState.sameAs(loadStoredStateLocked(database, SHARED_USER_ID, root.getAbsolutePath()))) return;
        Map<String, NexBoxMediaEntry> indexed = new HashMap<>();
        for (NexBoxMediaEntry entry : queryEntriesLocked(database,
                NexBoxMediaContract.COL_USER_ID + "=? AND " + NexBoxMediaContract.COL_ROOT_PATH + "=?",
                new String[]{String.valueOf(SHARED_USER_ID), root.getAbsolutePath()}, null)) {
            indexed.put(entry.getCanonicalPath(), entry);
        }
        database.beginTransaction();
        try {
            for (SharedMediaSnapshot.FileState file : snapshot.getFiles()) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Media scan interrupted");
                NexBoxMediaEntry existing = indexed.remove(file.getCanonicalPath());
                if (existing == null || !file.matches(existing)) {
                    upsertFileSnapshotLocked(database, SHARED_USER_ID, file, null, null, existing, null, 0L);
                }
            }
            for (NexBoxMediaEntry missing : indexed.values()) {
                database.delete(NexBoxMediaContract.TABLE_MEDIA, NexBoxMediaContract.COL_ID + "=?",
                        new String[]{String.valueOf(missing.getId())});
            }
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Media scan interrupted");
            // Saving this exact snapshot cannot mark an unrelated, later filesystem walk as indexed.
            saveRootStateLocked(database, SHARED_USER_ID, root.getAbsolutePath(), currentState);
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
        }
    }

    private static NexBoxMediaEntry upsertFileLocked(SQLiteDatabase database, int userId, File file, int mediaType,
                                                    String forcedMimeType) throws IOException {
        ensureRootExists(file.getParentFile());
        SharedMediaSnapshot.FileState state = SharedMediaSnapshot.FileState.capture(file, mediaType);
        Long existingId = findRowIdByCanonicalPathLocked(database, SHARED_USER_ID, state.getCanonicalPath());
        NexBoxMediaEntry existing = existingId != null ? getIndexedEntryLocked(database, existingId) : null;
        if (existing != null && state.matches(existing)) return existing;
        return upsertFileSnapshotLocked(database, userId, state, forcedMimeType, null, existing, null, 0L);
    }

    private static NexBoxMediaEntry upsertFileSnapshotLocked(SQLiteDatabase database, int userId,
            SharedMediaSnapshot.FileState state, String forcedMimeType, NexBoxMediaOwner creationOwner,
            NexBoxMediaEntry existing, MediaMetadata preparedMetadata, long sourceDateTaken) {
        File file = state.getFile();
        String canonicalPath = state.getCanonicalPath();
        Long existingId = existing != null ? existing.getId() : null;
        int mediaType = state.getMediaType();
        if (existing != null) {
            mediaType = existing.getMediaType();
            if (TextUtils.isEmpty(forcedMimeType)) forcedMimeType = existing.getMimeType();
        }
        String relativePath = buildRelativePath(userId, file, mediaType);
        MediaMetadata metadata = preparedMetadata != null ? preparedMetadata : readMetadata(file, mediaType, forcedMimeType);
        long nowSeconds = state.getModifiedSeconds();
        // Publishing/closing a guest write updates file mtime, not its original capture time.
        long captureTime = existing != null && existing.getDateTaken() > 0
                ? existing.getDateTaken() : sourceDateTaken > 0 ? sourceDateTaken : state.getLastModified();

        ContentValues values = new ContentValues();
        values.put(NexBoxMediaContract.COL_USER_ID, SHARED_USER_ID);
        values.put(NexBoxMediaContract.COL_MEDIA_TYPE, mediaType);
        values.put(NexBoxMediaContract.COL_DISPLAY_NAME, file.getName());
        values.put(NexBoxMediaContract.COL_TITLE, titleFromDisplayName(file.getName()));
        values.put(NexBoxMediaContract.COL_MIME_TYPE, metadata.mimeType);
        values.put(NexBoxMediaContract.COL_SIZE, state.getSize());
        values.put(NexBoxMediaContract.COL_DATE_ADDED, existing != null ? existing.getDateAdded() : nowSeconds);
        values.put(NexBoxMediaContract.COL_DATE_MODIFIED, nowSeconds);
        values.put(NexBoxMediaContract.COL_DATE_TAKEN, captureTime);
        values.put(NexBoxMediaContract.COL_RELATIVE_PATH, relativePath);
        values.put(NexBoxMediaContract.COL_BUCKET_DISPLAY_NAME, bucketDisplayName(relativePath));
        values.put(NexBoxMediaContract.COL_BUCKET_ID, bucketId(relativePath));
        values.put(NexBoxMediaContract.COL_WIDTH, metadata.width);
        values.put(NexBoxMediaContract.COL_HEIGHT, metadata.height);
        values.put(NexBoxMediaContract.COL_DURATION, metadata.duration);
        values.put(NexBoxMediaContract.COL_IS_PENDING, existing != null ? existing.getIsPending() : 0);
        values.put(NexBoxMediaContract.COL_DATA, file.getAbsolutePath());
        values.put(NexBoxMediaContract.COL_CANONICAL_PATH, canonicalPath);
        values.put(NexBoxMediaContract.COL_ROOT_PATH, scanRootFor(file).getAbsolutePath());
        // A scan cannot know who created an unindexed file. Existing ownership is immutable,
        // including UNKNOWN; only the fresh host-import path supplies creationOwner here.
        if (existingId == null) putCreationOwner(values, creationOwner);

        long rowId;
        if (existingId != null) {
            database.update(
                    NexBoxMediaContract.TABLE_MEDIA,
                    values,
                    NexBoxMediaContract.COL_ID + "=?",
                    new String[]{String.valueOf(existingId)}
            );
            rowId = existingId;
        } else {
            rowId = database.insertOrThrow(NexBoxMediaContract.TABLE_MEDIA, null, values);
        }
        return new NexBoxMediaEntry(
                rowId,
                SHARED_USER_ID,
                mediaType,
                file.getName(),
                titleFromDisplayName(file.getName()),
                metadata.mimeType,
                state.getSize(),
                existing != null ? existing.getDateAdded() : nowSeconds,
                nowSeconds,
                captureTime,
                relativePath,
                bucketDisplayName(relativePath),
                bucketId(relativePath),
                metadata.width,
                metadata.height,
                metadata.duration,
                existing != null ? existing.getIsPending() : 0,
                file.getAbsolutePath(),
                canonicalPath,
                values.getAsString(NexBoxMediaContract.COL_ROOT_PATH),
                existing == null ? creationOwner : existing.getOwner()
        );
    }

    private static List<NexBoxMediaEntry> queryEntriesLocked(SQLiteDatabase database, String selection, String[] selectionArgs, String sortOrder) {
        List<NexBoxMediaEntry> entries = new ArrayList<>();
        try (Cursor cursor = database.query(
                NexBoxMediaContract.TABLE_MEDIA,
                null,
                selection,
                selectionArgs,
                null,
                null,
                sortOrder
        )) {
            while (cursor.moveToNext()) {
                entries.add(readEntry(cursor));
            }
        }
        return entries;
    }

    private static NexBoxMediaEntry readEntry(Cursor cursor) {
        return new NexBoxMediaEntry(
                cursor.getLong(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_ID)),
                cursor.getInt(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_USER_ID)),
                cursor.getInt(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_MEDIA_TYPE)),
                cursor.getString(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_DISPLAY_NAME)),
                cursor.getString(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_TITLE)),
                cursor.getString(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_MIME_TYPE)),
                cursor.getLong(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_SIZE)),
                cursor.getLong(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_DATE_ADDED)),
                cursor.getLong(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_DATE_MODIFIED)),
                cursor.getLong(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_DATE_TAKEN)),
                cursor.getString(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_RELATIVE_PATH)),
                cursor.getString(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_BUCKET_DISPLAY_NAME)),
                cursor.getInt(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_BUCKET_ID)),
                cursor.getInt(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_WIDTH)),
                cursor.getInt(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_HEIGHT)),
                cursor.getLong(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_DURATION)),
                cursor.getInt(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_IS_PENDING)),
                cursor.getString(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_DATA)),
                cursor.getString(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_CANONICAL_PATH)),
                cursor.getString(cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_ROOT_PATH)),
                readOwner(cursor)
        );
    }

    private static NexBoxMediaOwner readOwner(Cursor cursor) {
        int packageIndex = cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_OWNER_PACKAGE_NAME);
        int userIndex = cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_OWNER_USER_ID);
        int generationIndex = cursor.getColumnIndexOrThrow(NexBoxMediaContract.COL_OWNER_USER_GENERATION);
        return NexBoxMediaOwner.fromStored(cursor.getString(packageIndex),
                cursor.isNull(userIndex) ? null : cursor.getInt(userIndex),
                cursor.isNull(generationIndex) ? null : cursor.getLong(generationIndex));
    }

    private static void putCreationOwner(ContentValues values, NexBoxMediaOwner owner) {
        // This helper is used only for new rows. Never retain a caller-supplied tuple,
        // or let a host/unknown creator inherit virtual-user fields from reused values.
        values.putNull(NexBoxMediaContract.COL_OWNER_PACKAGE_NAME);
        values.putNull(NexBoxMediaContract.COL_OWNER_USER_ID);
        values.putNull(NexBoxMediaContract.COL_OWNER_USER_GENERATION);
        if (owner == null) return;
        values.put(NexBoxMediaContract.COL_OWNER_PACKAGE_NAME, owner.getPackageName());
        if (owner.isGuest()) {
            values.put(NexBoxMediaContract.COL_OWNER_USER_ID, owner.getUserId());
            values.put(NexBoxMediaContract.COL_OWNER_USER_GENERATION, owner.getUserGeneration());
        }
    }

    private static String buildSelection(Uri uri, int userId, int mediaType, String selection) {
        requireSupportedUri(uri);
        StringBuilder builder = new StringBuilder();
        builder.append(NexBoxMediaContract.COL_USER_ID).append("=").append(SHARED_USER_ID);
        if (NexBoxMediaContract.isDownloadsUri(uri)) {
            builder.append(" AND ").append(NexBoxMediaContract.COL_ROOT_PATH).append("=")
                    .append(DatabaseUtils.sqlEscapeString(getDownloadsRoot().getAbsolutePath()));
        }
        if (mediaType != MediaStore.Files.FileColumns.MEDIA_TYPE_NONE) {
            builder.append(" AND ").append(NexBoxMediaContract.COL_MEDIA_TYPE).append("=").append(mediaType);
        }
        long rowId = NexBoxMediaContract.getIdFromUri(uri);
        if (rowId > 0) {
            builder.append(" AND ").append(NexBoxMediaContract.COL_ID).append("=").append(rowId);
        }
        if (!TextUtils.isEmpty(selection)) {
            builder.append(" AND (").append(selection).append(")");
        }
        return builder.toString();
    }

    private static String[] buildSelectionArgs(Uri uri, int userId, String[] selectionArgs) {
        return selectionArgs;
    }

    private static int resolveMediaType(Uri uri) {
        requireSupportedUri(uri);
        if (NexBoxMediaContract.isImagesUri(uri)) {
            return MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE;
        }
        if (NexBoxMediaContract.isVideosUri(uri)) {
            return MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO;
        }
        return MediaStore.Files.FileColumns.MEDIA_TYPE_NONE;
    }

    private static void requireSupportedUri(Uri uri) {
        if (!NexBoxMediaContract.isSupportedCollectionUri(uri)) {
            throw new IllegalArgumentException("Unsupported media collection URI");
        }
    }

    private static Long findRowIdByCanonicalPathLocked(SQLiteDatabase database, int userId, String canonicalPath) {
        try (Cursor cursor = database.query(
                NexBoxMediaContract.TABLE_MEDIA,
                new String[]{NexBoxMediaContract.COL_ID},
                NexBoxMediaContract.COL_USER_ID + "=? AND " + NexBoxMediaContract.COL_CANONICAL_PATH + "=?",
                new String[]{String.valueOf(userId), canonicalPath},
                null,
                null,
                null
        )) {
            if (cursor.moveToFirst()) {
                return cursor.getLong(0);
            }
        }
        return null;
    }

    private static RootState loadStoredStateLocked(SQLiteDatabase database, int userId, String rootPath) {
        try (Cursor cursor = database.query(
                NexBoxMediaContract.TABLE_SCAN_STATE,
                null,
                NexBoxMediaContract.STATE_COL_USER_ID + "=? AND " + NexBoxMediaContract.STATE_COL_ROOT_PATH + "=?",
                new String[]{String.valueOf(userId), rootPath},
                null,
                null,
                null
        )) {
            if (cursor.moveToFirst()) {
                return new RootState(
                        cursor.getLong(cursor.getColumnIndexOrThrow(NexBoxMediaContract.STATE_COL_ROOT_LAST_MODIFIED)),
                        cursor.getInt(cursor.getColumnIndexOrThrow(NexBoxMediaContract.STATE_COL_FILE_COUNT)),
                        cursor.getLong(cursor.getColumnIndexOrThrow(NexBoxMediaContract.STATE_COL_MAX_MODIFIED))
                );
            }
        }
        return RootState.EMPTY;
    }

    private static void saveRootStateLocked(SQLiteDatabase database, int userId, String rootPath, RootState state) {
        ContentValues values = new ContentValues();
        values.put(NexBoxMediaContract.STATE_COL_USER_ID, userId);
        values.put(NexBoxMediaContract.STATE_COL_ROOT_PATH, rootPath);
        values.put(NexBoxMediaContract.STATE_COL_ROOT_LAST_MODIFIED, state.rootLastModified);
        values.put(NexBoxMediaContract.STATE_COL_FILE_COUNT, state.fileCount);
        values.put(NexBoxMediaContract.STATE_COL_MAX_MODIFIED, state.maxModified);
        int updated = database.update(
                NexBoxMediaContract.TABLE_SCAN_STATE,
                values,
                NexBoxMediaContract.STATE_COL_USER_ID + "=? AND " + NexBoxMediaContract.STATE_COL_ROOT_PATH + "=?",
                new String[]{String.valueOf(userId), rootPath}
        );
        if (updated == 0) {
            database.insert(NexBoxMediaContract.TABLE_SCAN_STATE, null, values);
        }
    }

    private static void refreshStoredState(int userId, int mediaType) {
        synchronized (DB_LOCK) {
            SQLiteDatabase database = getDatabaseLocked();
            // A guest can write a new file directly while an import is in progress.
            // Invalidate rather than declaring that unindexed filesystem snapshot fresh.
            database.delete(NexBoxMediaContract.TABLE_SCAN_STATE,
                    NexBoxMediaContract.STATE_COL_USER_ID + "=?", new String[]{String.valueOf(SHARED_USER_ID)});
        }
    }

    private static SQLiteDatabase getDatabaseLocked() {
        if (sDatabase != null && sDatabase.isOpen()) {
            return sDatabase;
        }
        BEnvironment.load();
        File databaseFile = new File(BEnvironment.getSystemDir(), DATABASE_NAME);
        SQLiteDatabase database = SQLiteDatabase.openOrCreateDatabase(databaseFile, null);
        try {
            ensureSchemaLocked(database);
            relocateStoragePathsLocked(database);
            sDatabase = database;
            return database;
        } catch (RuntimeException failure) {
            database.close();
            throw failure;
        }
    }

    /** Rebase the index before any missing-file cleanup can mistake moved media for deletions. */
    private static void relocateStoragePathsLocked(SQLiteDatabase database) {
        if (BEnvironment.getLegacyRootMappings().isEmpty()) return;
        database.beginTransaction();
        try {
            String[] pathColumns = {NexBoxMediaContract.COL_DATA,
                    NexBoxMediaContract.COL_CANONICAL_PATH, NexBoxMediaContract.COL_ROOT_PATH};
            try (Cursor cursor = database.query(NexBoxMediaContract.TABLE_MEDIA,
                    new String[]{NexBoxMediaContract.COL_ID, pathColumns[0], pathColumns[1], pathColumns[2]},
                    null, null, null, null, null)) {
                while (cursor.moveToNext()) {
                    ContentValues values = new ContentValues();
                    for (int i = 0; i < pathColumns.length; i++) {
                        String oldPath = cursor.getString(i + 1);
                        String relocated = BEnvironment.relocateLegacyPath(oldPath);
                        if (oldPath != null && !oldPath.equals(relocated)) values.put(pathColumns[i], relocated);
                    }
                    if (values.size() > 0) database.update(NexBoxMediaContract.TABLE_MEDIA, values,
                            NexBoxMediaContract.COL_ID + "=?", new String[]{String.valueOf(cursor.getLong(0))});
                }
            }
            try (Cursor cursor = database.query(NexBoxMediaContract.TABLE_SCAN_STATE,
                    new String[]{NexBoxMediaContract.STATE_COL_USER_ID, NexBoxMediaContract.STATE_COL_ROOT_PATH},
                    null, null, null, null, null)) {
                while (cursor.moveToNext()) {
                    String oldPath = cursor.getString(1);
                    String relocated = BEnvironment.relocateLegacyPath(oldPath);
                    if (oldPath.equals(relocated)) continue;
                    ContentValues values = new ContentValues();
                    values.put(NexBoxMediaContract.STATE_COL_ROOT_PATH, relocated);
                    database.update(NexBoxMediaContract.TABLE_SCAN_STATE, values,
                            NexBoxMediaContract.STATE_COL_USER_ID + "=? AND "
                                    + NexBoxMediaContract.STATE_COL_ROOT_PATH + "=?",
                            new String[]{String.valueOf(cursor.getInt(0)), oldPath});
                }
            }
            SharedMediaMigrationJournal.relocateStoragePaths(database);
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
        }
    }

    private static void ensureSchemaLocked(SQLiteDatabase database) {
        int version = database.getVersion();
        if (version == DATABASE_VERSION) return;
        if (version > DATABASE_VERSION) throw new IllegalStateException("Media index is from a newer version");
        database.beginTransaction();
        try {
            database.execSQL(
                    "CREATE TABLE IF NOT EXISTS " + NexBoxMediaContract.TABLE_MEDIA + " ("
                            + NexBoxMediaContract.COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, "
                            + NexBoxMediaContract.COL_USER_ID + " INTEGER NOT NULL, "
                            + NexBoxMediaContract.COL_MEDIA_TYPE + " INTEGER NOT NULL, "
                            + NexBoxMediaContract.COL_DISPLAY_NAME + " TEXT NOT NULL, "
                            + NexBoxMediaContract.COL_TITLE + " TEXT, "
                            + NexBoxMediaContract.COL_MIME_TYPE + " TEXT, "
                            + NexBoxMediaContract.COL_SIZE + " INTEGER NOT NULL DEFAULT 0, "
                            + NexBoxMediaContract.COL_DATE_ADDED + " INTEGER NOT NULL DEFAULT 0, "
                            + NexBoxMediaContract.COL_DATE_MODIFIED + " INTEGER NOT NULL DEFAULT 0, "
                            + NexBoxMediaContract.COL_DATE_TAKEN + " INTEGER NOT NULL DEFAULT 0, "
                            + NexBoxMediaContract.COL_RELATIVE_PATH + " TEXT NOT NULL, "
                            + NexBoxMediaContract.COL_BUCKET_DISPLAY_NAME + " TEXT, "
                            + NexBoxMediaContract.COL_BUCKET_ID + " INTEGER NOT NULL DEFAULT 0, "
                            + NexBoxMediaContract.COL_WIDTH + " INTEGER NOT NULL DEFAULT 0, "
                            + NexBoxMediaContract.COL_HEIGHT + " INTEGER NOT NULL DEFAULT 0, "
                            + NexBoxMediaContract.COL_DURATION + " INTEGER NOT NULL DEFAULT 0, "
                            + NexBoxMediaContract.COL_IS_PENDING + " INTEGER NOT NULL DEFAULT 0, "
                            + NexBoxMediaContract.COL_DATA + " TEXT NOT NULL, "
                            + NexBoxMediaContract.COL_CANONICAL_PATH + " TEXT NOT NULL, "
                            + NexBoxMediaContract.COL_ROOT_PATH + " TEXT NOT NULL"
                            + ")"
            );
            database.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS idx_media_user_path ON "
                            + NexBoxMediaContract.TABLE_MEDIA + "("
                            + NexBoxMediaContract.COL_USER_ID + ", "
                            + NexBoxMediaContract.COL_CANONICAL_PATH + ")"
            );
            database.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_media_user_type ON "
                            + NexBoxMediaContract.TABLE_MEDIA + "("
                            + NexBoxMediaContract.COL_USER_ID + ", "
                            + NexBoxMediaContract.COL_MEDIA_TYPE + ")"
            );
            database.execSQL(
                    "CREATE TABLE IF NOT EXISTS " + NexBoxMediaContract.TABLE_SCAN_STATE + " ("
                            + NexBoxMediaContract.STATE_COL_USER_ID + " INTEGER NOT NULL, "
                            + NexBoxMediaContract.STATE_COL_ROOT_PATH + " TEXT NOT NULL, "
                            + NexBoxMediaContract.STATE_COL_ROOT_LAST_MODIFIED + " INTEGER NOT NULL DEFAULT 0, "
                            + NexBoxMediaContract.STATE_COL_FILE_COUNT + " INTEGER NOT NULL DEFAULT 0, "
                            + NexBoxMediaContract.STATE_COL_MAX_MODIFIED + " INTEGER NOT NULL DEFAULT 0, "
                            + "PRIMARY KEY (" + NexBoxMediaContract.STATE_COL_USER_ID + ", " + NexBoxMediaContract.STATE_COL_ROOT_PATH + ")"
                            + ")"
            );
            SharedMediaMigrationJournal.createSchema(database);
            ensureOwnerColumns(database);
            database.setVersion(DATABASE_VERSION);
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
        }
    }

    /** Additive migration only: existing files, row IDs, shared namespace and unknown owners survive. */
    private static void ensureOwnerColumns(SQLiteDatabase database) {
        Set<String> columns = new HashSet<>();
        try (Cursor cursor = database.rawQuery("PRAGMA table_info(" + NexBoxMediaContract.TABLE_MEDIA + ")", null)) {
            int nameIndex = cursor.getColumnIndexOrThrow("name");
            while (cursor.moveToNext()) columns.add(cursor.getString(nameIndex));
        }
        for (String column : new String[]{NexBoxMediaContract.COL_OWNER_PACKAGE_NAME,
                NexBoxMediaContract.COL_OWNER_USER_ID, NexBoxMediaContract.COL_OWNER_USER_GENERATION}) {
            if (!columns.contains(column)) {
                String type = NexBoxMediaContract.COL_OWNER_PACKAGE_NAME.equals(column) ? " TEXT" : " INTEGER";
                database.execSQL("ALTER TABLE " + NexBoxMediaContract.TABLE_MEDIA + " ADD COLUMN " + column + type);
            }
        }
    }

    @FunctionalInterface
    private interface StoreWork<T> { T run() throws IOException; }

    private static <T> T withStoreLock(StoreWork<T> work) throws IOException {
        synchronized (DB_LOCK) {
            if (sLockDepth > 0) return work.run();
            BEnvironment.load();
            // SQLite serializes rows, not filesystem copies/renames. All host/provider/user
            // cleanup processes must share this lock as well as the in-process monitor.
            try (RandomAccessFile lockFile = new RandomAccessFile(new File(BEnvironment.getSystemDir(), "shared-media.lock"), "rw");
                 FileLock ignored = lockFile.getChannel().lock()) {
                sLockDepth++;
                try { return work.run(); }
                finally { sLockDepth--; }
            }
        }
    }

    private static <T> T withStoreLockUnchecked(StoreWork<T> work) {
        try { return withStoreLock(work); }
        catch (IOException failure) { throw new IllegalStateException("Shared gallery storage is unavailable", failure); }
    }

    private static void prepareSharedStoreLocked() throws IOException {
        ensureRoots(SHARED_USER_ID);
        File marker = new File(getSharedMediaRoot(), ".nomedia");
        if (!marker.exists() && !marker.createNewFile()) throw new IOException("Could not protect the shared gallery from media scanning");
        SQLiteDatabase database = getDatabaseLocked();
        if (!sLegacyImported) {
            migrateLegacyMediaLocked(database);
            sLegacyImported = true;
        }
    }

    private static File[] getScanRoots() {
        File[] roots = new File[]{new File(getSharedMediaRoot(), "DCIM"),
                new File(getSharedMediaRoot(), "Pictures"), new File(getSharedMediaRoot(), "Movies"), getDownloadsRoot()};
        String base = canonicalPath(getSharedMediaRoot()) + File.separator;
        for (File root : roots) if (!canonicalPath(root).startsWith(base)) {
            throw new SecurityException("Media directory leaves the shared gallery");
        }
        return roots;
    }

    private static File scanRootFor(File file) {
        String path = canonicalPath(file);
        for (File root : getScanRoots()) {
            if (path.startsWith(canonicalPath(root) + File.separator)) return root;
        }
        throw new SecurityException("Media path is outside the shared gallery");
    }

    private static File requireSharedFile(File file) throws IOException {
        File canonical = SharedMediaFiles.requireInside(getSharedMediaRoot(), file);
        scanRootFor(canonical);
        return canonical;
    }

    private static Handler writerHandler() {
        synchronized (DB_LOCK) {
            if (sWriterHandler == null) {
                HandlerThread thread = new HandlerThread("NexBoxMediaWriter");
                thread.start();
                sWriterHandler = new Handler(thread.getLooper());
            }
            return sWriterHandler;
        }
    }

    private static void copyAtomically(InputStream input, File target) throws IOException {
        requireSharedFile(target);
        SharedMediaFiles.copyAtomically(input, getSharedMediaRoot(), target,
                (temporary, destination) -> com.nexbox.core.core.NativeCore.publishMediaFile(
                        temporary.getAbsolutePath(), destination.getAbsolutePath()));
    }

    private static void migrateLegacyMediaLocked(SQLiteDatabase database) throws IOException {
        migrateLegacyMediaLocked(database, null);
    }

    private static void migrateLegacyMediaLocked(SQLiteDatabase database, Integer onlyUserId) throws IOException {
        // Keep both the original files and original indexed IDs. A durable source manifest
        // prevents a deleted shared item from reappearing from its old backup on next scan.
        List<NexBoxMediaEntry> legacyEntries = queryEntriesLocked(database,
                NexBoxMediaContract.COL_USER_ID + "<>?", new String[]{String.valueOf(SHARED_USER_ID)}, null);
        for (NexBoxMediaEntry entry : legacyEntries) {
            if (onlyUserId != null && entry.getUserId() != onlyUserId) continue;
            File source = new File(entry.getFilePath());
            if (source.isFile()) migrateLegacyFileLocked(database, entry.getUserId(), source, entry);
        }
        File externalRoot = BEnvironment.getExternalVirtualRoot();
        if (externalRoot == null) return;
        File userRoot = new File(externalRoot, "storage/emulated");
        File[] userDirs = userRoot.listFiles();
        if (userDirs == null) {
            if (userRoot.exists()) throw new IOException("Legacy gallery directories are unreadable");
            return;
        }
        for (File userDir : userDirs) {
            int userId;
            try { userId = Integer.parseInt(userDir.getName()); }
            catch (NumberFormatException ignored) { continue; }
            if (onlyUserId != null && userId != onlyUserId) continue;
            if (userId < 0 || !userDir.isDirectory()
                    || !canonicalPath(userDir).equals(new File(canonicalPath(userRoot), userDir.getName()).getPath())) continue;
            for (String root : new String[]{"DCIM", "Pictures", "Movies", "Download"}) {
                for (File source : collectMediaFiles(new File(userDir, root),
                        MediaStore.Files.FileColumns.MEDIA_TYPE_NONE, "Download".equals(root))) {
                    migrateLegacyFileLocked(database, userId, source, null);
                }
            }
        }
    }

    private static void migrateLegacyFileLocked(SQLiteDatabase database, int userId, File source,
                                                NexBoxMediaEntry existing) throws IOException {
        File external = BEnvironment.getExternalVirtualRoot();
        if (external == null) throw new IOException("Legacy gallery storage is unavailable");
        String sourcePath = source.getCanonicalPath();
        String relative = null;
        String sourceKind = null;
        for (String legacyRoot : new String[]{NexBoxMediaContract.LEGACY_ROOT_IMAGES,
                NexBoxMediaContract.LEGACY_ROOT_VIDEOS, "DCIM/", "Pictures/", "Movies/",
                NexBoxMediaContract.ROOT_DOWNLOADS}) {
            String root = new File(BEnvironment.getExternalUserDir(userId), legacyRoot).getCanonicalPath() + File.separator;
            if (sourcePath.startsWith(root)) {
                relative = sourcePath.substring(root.length());
                sourceKind = legacyRoot.equals(NexBoxMediaContract.LEGACY_ROOT_IMAGES) ? "images"
                        : legacyRoot.equals(NexBoxMediaContract.LEGACY_ROOT_VIDEOS) ? "videos" : legacyRoot.replace("/", "");
                break;
            }
        }
        if (relative == null || !sourcePath.startsWith(external.getCanonicalPath() + File.separator)) {
            throw new IOException("Legacy media path is outside the container gallery");
        }
        if (SharedMediaMigrationJournal.contains(database, sourcePath)) return;
        int mediaType = existing != null ? existing.getMediaType()
                : NexBoxMediaContract.mediaTypeForMime(NexBoxMediaContract.inferMimeType(source));
        File root = "Download".equals(sourceKind) ? getDownloadsRoot()
                : mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO ? getVideosRoot(SHARED_USER_ID) : getImagesRoot(SHARED_USER_ID);
        File target = requireSharedFile(new File(root, "Imported/user_" + userId + "/" + sourceKind + "/" + relative));
        ensureRootExists(target.getParentFile());
        // A crash can leave a completed copy before its database transaction commits.
        // Reuse only byte-identical copies; never overwrite an unrelated name collision.
        if (target.exists() && (findRowIdByCanonicalPathLocked(database, SHARED_USER_ID, canonicalPath(target)) != null
                || !SharedMediaFiles.sameContent(source, target))) target = uniqueFile(target.getParentFile(), target.getName());
        if (!target.exists()) {
            long size = source.length();
            long modified = source.lastModified();
            try (InputStream input = new FileInputStream(source)) { copyAtomically(input, target); }
            if (source.length() != size || source.lastModified() != modified || target.length() != size) {
                if (!target.delete()) Slog.w(TAG, "Could not remove an interrupted legacy copy");
                throw new IOException("Legacy media changed while being copied");
            }
            if (!target.setLastModified(modified)) Slog.w(TAG, "Could not preserve a migrated media timestamp");
        }
        final File migratedTarget = target;
        SharedMediaMigrationJournal.commit(database, sourcePath, target.getAbsolutePath(), () -> {
            if (existing != null) {
                ContentValues moved = new ContentValues();
                moved.put(NexBoxMediaContract.COL_USER_ID, SHARED_USER_ID);
                moved.put(NexBoxMediaContract.COL_DATA, migratedTarget.getAbsolutePath());
                moved.put(NexBoxMediaContract.COL_CANONICAL_PATH, migratedTarget.getCanonicalPath());
                moved.put(NexBoxMediaContract.COL_ROOT_PATH, scanRootFor(migratedTarget).getAbsolutePath());
                String relativePath = buildRelativePath(SHARED_USER_ID, migratedTarget, mediaType);
                moved.put(NexBoxMediaContract.COL_RELATIVE_PATH, relativePath);
                moved.put(NexBoxMediaContract.COL_BUCKET_DISPLAY_NAME, "NexBox");
                moved.put(NexBoxMediaContract.COL_BUCKET_ID, "nexbox".hashCode());
                database.update(NexBoxMediaContract.TABLE_MEDIA, moved,
                        NexBoxMediaContract.COL_ID + "=?", new String[]{String.valueOf(existing.getId())});
            } else upsertFileLocked(database, SHARED_USER_ID, migratedTarget, mediaType, null);
        });
    }

    public static void notifyChanged() {
        try {
            Context context = com.nexbox.core.NexBoxCore.getContext();
            context.getContentResolver().notifyChange(NexBoxMediaContract.buildPrivateCollectionUri(MediaStore.Files.FileColumns.MEDIA_TYPE_NONE, SHARED_USER_ID), null);
            context.getContentResolver().notifyChange(NexBoxMediaContract.buildPrivateCollectionUri(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE, SHARED_USER_ID), null);
            context.getContentResolver().notifyChange(NexBoxMediaContract.buildPrivateCollectionUri(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO, SHARED_USER_ID), null);
            context.getContentResolver().notifyChange(NexBoxMediaContract.toPrivateUri(
                    NexBoxMediaContract.buildPublicDownloadsUri(), SHARED_USER_ID), null);
        } catch (Exception failure) { Slog.w(TAG, "Could not notify gallery observers", failure); }
    }

    private static void ensureRoots(int userId) {
        ensureRootExists(getImagesRoot(userId));
        ensureRootExists(getVideosRoot(userId));
        for (File root : getScanRoots()) ensureRootExists(root);
    }

    private static void ensureRootExists(File root) {
        if (root == null) throw new IllegalStateException("Missing gallery directory");
        if (!root.isDirectory() && !root.mkdirs() && !root.isDirectory()) throw new IllegalStateException("Gallery directory is unavailable");
    }

    private static String canonicalPath(File file) {
        try {
            return file.getCanonicalPath();
        } catch (IOException e) {
            return file.getAbsolutePath();
        }
    }

    private static boolean isDownloadsRoot(File root) {
        return root != null && canonicalPath(root).equals(canonicalPath(getDownloadsRoot()));
    }

    private static List<File> collectMediaFiles(File root, int mediaType, boolean includeOrdinaryFiles) throws IOException {
        List<File> files = new ArrayList<>();
        for (SharedMediaSnapshot.FileState state : SharedMediaSnapshot.capture(root, includeOrdinaryFiles).getFiles()) {
            if (mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_NONE || mediaType == state.getMediaType()) {
                files.add(state.getFile());
            }
        }
        return files;
    }

    private static SourceMetadata querySourceMetadata(Context context, Uri uri, CancellationSignal cancellation) {
        SourceMetadata source = new SourceMetadata();
        try (Cursor cursor = context.getContentResolver().query(uri, null, null, null, null, cancellation)) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME);
                if (nameColumn >= 0) source.displayName = cursor.getString(nameColumn);
                source.dateTaken = positiveColumn(cursor, MediaStore.MediaColumns.DATE_TAKEN);
                if (source.dateTaken == 0) source.dateTaken = positiveColumn(cursor,
                        android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED);
                if (source.dateTaken == 0) source.dateTaken = positiveColumn(cursor,
                        MediaStore.MediaColumns.DATE_MODIFIED) * 1000L;
            }
        } catch (OperationCanceledException cancelled) {
            throw cancelled;
        } catch (Exception e) {
            Slog.w(TAG, "Source provider did not expose media metadata", e);
        }
        if ("file".equals(uri.getScheme()) && source.dateTaken == 0 && uri.getPath() != null)
            source.dateTaken = new File(uri.getPath()).lastModified();
        String lastSegment = uri.getLastPathSegment();
        if (TextUtils.isEmpty(source.displayName) && !TextUtils.isEmpty(lastSegment)) {
            int slash = lastSegment.lastIndexOf('/');
            source.displayName = slash >= 0 ? lastSegment.substring(slash + 1) : lastSegment;
        }
        return source;
    }

    private static long positiveColumn(Cursor cursor, String name) {
        int column = cursor.getColumnIndex(name);
        return column >= 0 && !cursor.isNull(column) ? Math.max(0, cursor.getLong(column)) : 0;
    }

    private static final class SourceMetadata {
        String displayName;
        long dateTaken;
    }

    private static String guessMimeFromName(String displayName) {
        if (TextUtils.isEmpty(displayName)) {
            return null;
        }
        String extension = MimeTypeMap.getFileExtensionFromUrl(displayName);
        if (TextUtils.isEmpty(extension)) {
            int dotIndex = displayName.lastIndexOf('.');
            if (dotIndex >= 0 && dotIndex < displayName.length() - 1) {
                extension = displayName.substring(dotIndex + 1);
            }
        }
        if (TextUtils.isEmpty(extension)) {
            return null;
        }
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.toLowerCase(Locale.ROOT));
    }

    private static String buildSafeDisplayName(String displayName, String mimeType, int mediaType) {
        String cleaned = TextUtils.isEmpty(displayName) ? "media_" + System.currentTimeMillis() : displayName.trim();
        cleaned = cleaned.replaceAll("[\\\\/:*?\"<>|]+", "_");
        if (TextUtils.isEmpty(cleaned) || cleaned.equals(".") || cleaned.equals("..")) {
            cleaned = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    ? "video_" + System.currentTimeMillis()
                    : mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
                    ? "image_" + System.currentTimeMillis() : "file_" + System.currentTimeMillis();
        }
        if (cleaned.startsWith(".")) cleaned = "media" + cleaned;
        if (mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_NONE) return cleaned;
        if (NexBoxMediaContract.mediaTypeForMime(guessMimeFromName(cleaned)) != mediaType) {
            String extension = TextUtils.isEmpty(mimeType) ? null : MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType);
            if (TextUtils.isEmpty(extension)) extension = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO ? "mp4" : "jpg";
            cleaned = cleaned + "." + extension;
        }
        return cleaned;
    }

    private static File uniqueFile(File directory, String displayName) {
        File candidate = new File(directory, displayName);
        if (!candidate.exists()) {
            return candidate;
        }
        String baseName = displayName;
        String extension = "";
        int dotIndex = displayName.lastIndexOf('.');
        if (dotIndex > 0) {
            baseName = displayName.substring(0, dotIndex);
            extension = displayName.substring(dotIndex);
        }
        int suffix = 1;
        while (candidate.exists()) {
            candidate = new File(directory, baseName + "_" + suffix + extension);
            suffix++;
        }
        return candidate;
    }

    private static String titleFromDisplayName(String displayName) {
        if (TextUtils.isEmpty(displayName)) {
            return "";
        }
        int dotIndex = displayName.lastIndexOf('.');
        return dotIndex > 0 ? displayName.substring(0, dotIndex) : displayName;
    }

    private static String normalizeRelativePath(String relativePath, int mediaType) {
        String fallback = NexBoxMediaContract.defaultRelativePathForMediaType(mediaType);
        if (TextUtils.isEmpty(relativePath)) {
            return fallback;
        }
        String normalized = relativePath.replace('\\', '/');
        if (!normalized.endsWith("/")) {
            normalized = normalized + "/";
        }
        boolean downloads = normalized.startsWith(NexBoxMediaContract.ROOT_DOWNLOADS);
        boolean visualDirectory = normalized.startsWith("DCIM/") || normalized.startsWith("Pictures/")
                || normalized.startsWith("Movies/");
        if ((!downloads && (!visualDirectory || mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_NONE))
                || normalized.indexOf('\0') >= 0 || normalized.contains("//")) {
            throw new IllegalArgumentException("Unsupported shared file directory");
        }
        for (String segment : normalized.split("/")) {
            if (segment.startsWith(".")) throw new IllegalArgumentException("Hidden or relative file directories are not supported");
        }
        return normalized;
    }

    private static File resolveTargetDir(int userId, String relativePath, int mediaType) throws IOException {
        String normalized = normalizeRelativePath(relativePath, mediaType);
        File directory = SharedMediaFiles.requireInside(getSharedMediaRoot(), new File(getSharedMediaRoot(), normalized));
        scanRootFor(new File(directory, ".path-check"));
        return directory;
    }

    private static String buildRelativePath(int userId, File file, int mediaType) {
        File root = getSharedMediaRoot();
        String rootPath = root.getAbsolutePath();
        String filePath = file.getParentFile() != null ? file.getParentFile().getAbsolutePath() : rootPath;
        String suffix = filePath.startsWith(rootPath) ? filePath.substring(rootPath.length()) : "";
        if (suffix.startsWith(File.separator)) {
            suffix = suffix.substring(1);
        }
        String base = "";
        if (TextUtils.isEmpty(suffix)) {
            return base;
        }
        return base + suffix.replace(File.separatorChar, '/') + "/";
    }

    private static String bucketDisplayName(String relativePath) {
        if (TextUtils.isEmpty(relativePath)) {
            return "NexBox";
        }
        String normalized = relativePath;
        if (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        int slash = normalized.lastIndexOf('/');
        return slash >= 0 ? normalized.substring(slash + 1) : normalized;
    }

    private static int bucketId(String relativePath) {
        return bucketDisplayName(relativePath).toLowerCase(Locale.ROOT).hashCode();
    }

    private static MediaMetadata readMetadata(File file, int mediaType, String forcedMimeType) {
        MediaMetadata metadata = new MediaMetadata();
        metadata.mimeType = !TextUtils.isEmpty(forcedMimeType) ? forcedMimeType : NexBoxMediaContract.inferMimeType(file);
        if (TextUtils.isEmpty(metadata.mimeType)) metadata.mimeType = "application/octet-stream";
        if (mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), options);
            metadata.width = Math.max(options.outWidth, 0);
            metadata.height = Math.max(options.outHeight, 0);
            return metadata;
        }

        if (mediaType != MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) return metadata;

        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            metadata.width = parseInt(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            metadata.height = parseInt(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            metadata.duration = parseLong(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
        } catch (Exception e) {
            Slog.w(TAG, "Failed to read video metadata for " + file.getName() + ": " + e.getMessage(), e);
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
        return metadata;
    }

    private static int parseInt(String value) {
        if (TextUtils.isEmpty(value)) {
            return 0;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static long parseLong(String value) {
        if (TextUtils.isEmpty(value)) {
            return 0L;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static final class MediaMetadata {
        private String mimeType;
        private int width;
        private int height;
        private long duration;
    }

    private static final class RootState {
        private static final RootState EMPTY = new RootState(0L, 0, 0L);

        private final long rootLastModified;
        private final int fileCount;
        private final long maxModified;

        private RootState(long rootLastModified, int fileCount, long maxModified) {
            this.rootLastModified = rootLastModified;
            this.fileCount = fileCount;
            this.maxModified = maxModified;
        }

        private boolean sameAs(RootState other) {
            return other != null
                    && rootLastModified == other.rootLastModified
                    && fileCount == other.fileCount
                    && maxModified == other.maxModified;
        }
    }
}
