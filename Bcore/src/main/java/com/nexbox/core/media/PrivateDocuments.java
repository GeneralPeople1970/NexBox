package com.nexbox.core.media;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.util.AtomicFile;
import android.util.Base64;
import android.webkit.MimeTypeMap;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.env.BEnvironment;
import com.nexbox.core.core.system.BProcessManagerService;
import com.nexbox.core.core.system.ProcessRecord;
import com.nexbox.core.core.system.pm.BPackageManagerService;
import com.nexbox.core.core.system.user.BUserHandle;
import com.nexbox.core.core.system.user.BUserManagerService;
import com.nexbox.core.core.system.xposed.XposedCallerGuard;
import com.nexbox.core.utils.compat.BundleCompat;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/** Core-process document ownership and persistable grants. Never addresses phone storage. */
public final class PrivateDocuments {
    private static final int MAX_SHARED_READ_GRANTS = 256;
    private static final Map<String, Bundle> sessions = new HashMap<>();
    private static JSONObject grants;
    private static final Map<String, ProcessRecord> temporary = new HashMap<>();
    private static final Map<String, List<SharedReadGrant>> sharedReadGrants = new HashMap<>();
    private static final AtomicFile store = new AtomicFile(new File(BEnvironment.getSystemDir(), "document-grants.json"));
    private PrivateDocuments() { }
    public static String authority() { return NexBoxCore.getHostPkg() + ".nexbox.Documents"; }
    static Object lock() { return BPackageManagerService.get().getLifecycleLock(); }
    static JSONObject grants() throws Exception {
        if (grants == null) grants = store.getBaseFile().exists() ? new JSONObject(new String(store.readFully(), StandardCharsets.UTF_8)) : new JSONObject();
        return grants;
    }
    private static void save(JSONObject next) throws Exception {
        FileOutputStream out = null;
        try { out = store.startWrite(); out.write(next.toString().getBytes(StandardCharsets.UTF_8)); store.finishWrite(out); grants = next; }
        catch (Exception failure) { if (out != null) store.failWrite(out); throw failure; }
    }
    private static ProcessRecord caller() {
        ProcessRecord p = XposedCallerGuard.requireGuest();
        com.nexbox.core.core.system.user.BUserInfo u = BUserManagerService.get().getUserInfo(p.userId);
        if (u == null || u.createTime != p.userGeneration || p.bActivityThread == null || !p.bActivityThread.asBinder().isBinderAlive())
            throw new SecurityException("Expired document caller");
        return p;
    }
    public static Bundle operation(String operation, Bundle request) {
        synchronized (lock()) {
            try {
                ProcessRecord p = caller();
                Bundle response = new Bundle();
                if ("checkUri".equals(operation)) {
                    Uri uri = BundleCompat.getParcelable(request, "uri", Uri.class);
                    response.putBoolean("granted", checkUri(p, uri, request.getInt("flags"), request.getBoolean("full")));
                    return response;
                }
                if ("session".equals(operation)) {
                    Intent intent = BundleCompat.getParcelable(request, "intent", Intent.class);
                    if (intent == null) throw new IllegalArgumentException("Missing selection intent");
                    long now = SystemClock.elapsedRealtime();
                    sessions.values().removeIf(s -> now - s.getLong("created") > 30 * 60_000);
                    if (sessions.size() >= 64) throw new IllegalStateException("Too many file pickers");
                    Bundle session = new Bundle();
                    session.putInt("user", p.userId); session.putLong("generation", p.userGeneration);
                    session.putString("package", p.getPackageName()); session.putParcelable("intent", intent);
                    session.putLong("created", now); session.putInt("pid", p.pid);
                    session.putBinder("process", p);
                    String token = UUID.randomUUID().toString(); sessions.put(token, session); response.putString("session", token);
                    return response;
                }
                if ("grantRead".equals(operation)) {
                    ProcessRecord grantor = caller();
                    if (request == null) throw new IllegalArgumentException("Missing document grant request");
                    Uri uri = BundleCompat.getParcelable(request, "uri", Uri.class);
                    String recipientPackage = request.getString("targetPackage");
                    int flags = request.getInt("flags");
                    grantRead(grantor, uri, recipientPackage, flags);
                    response.putBoolean("granted", true);
                    return response;
                }
                if ("revokeRead".equals(operation)) {
                    ProcessRecord grantor = caller();
                    if (request == null) throw new IllegalArgumentException("Missing document revoke request");
                    Uri uri = BundleCompat.getParcelable(request, "uri", Uri.class);
                    int flags = request.getInt("flags");
                    String recipientPackage = request.getString("targetPackage");
                    String id = requireSingleDocumentId(uri, grantor, flags);
                    List<SharedReadGrant> shares = sharedReadGrants.get(uri.toString());
                    if (shares != null) {
                        boolean ownsMatchingGrant = false;
                        boolean hasForeignMatchingGrant = false;
                        for (SharedReadGrant share : shares) {
                            if (!share.documentId.equals(id)
                                    || recipientPackage != null
                                    && !recipientPackage.equals(share.granteePackage)) continue;
                            if (share.grantorProcess == grantor
                                    && share.grantorPackage.equals(grantor.getPackageName())
                                    && share.grantorAppId == grantor.buid
                                    && share.userId == grantor.userId
                                    && share.generation == grantor.userGeneration) {
                                ownsMatchingGrant = true;
                            } else {
                                hasForeignMatchingGrant = true;
                            }
                        }
                        if (!ownsMatchingGrant && hasForeignMatchingGrant) {
                            throw new SecurityException(
                                    "Guest cannot revoke another process document grant");
                        }
                        shares.removeIf(share -> share.grantorProcess == grantor
                                && share.userId == grantor.userId
                                && share.generation == grantor.userGeneration
                                && share.grantorPackage.equals(grantor.getPackageName())
                                && (recipientPackage == null
                                || recipientPackage.equals(share.granteePackage))
                                && share.documentId.equals(id));
                        if (shares.isEmpty()) sharedReadGrants.remove(uri.toString());
                    }
                    response.putBoolean("revoked", true);
                    return response;
                }
                if ("listGrants".equals(operation)) {
                    if (request == null || !Boolean.TRUE.equals(BundleCompat.getValue(request, "incoming"))
                            || !(BundleCompat.getValue(request, "persistedOnly") instanceof Boolean)) {
                        throw new UnsupportedOperationException("Only this caller's incoming document grants are supported");
                    }
                    boolean persistedOnly = request.getBoolean("persistedOnly");
                    ArrayList<Bundle> list = new ArrayList<>();
                    for (String key : keys(grants())) {
                        JSONObject entry = grants().getJSONObject(key);
                        int persisted = entry.optInt("persisted");
                        if (!belongs(entry, p) || persisted == 0
                                && (persistedOnly || temporary.get(key) != p || entry.optInt("offered") == 0)) continue;
                        Bundle value = new Bundle(); value.putString("uri", entry.getString("uri"));
                        // Like UriGrantsManagerService, even an unfiltered list reports the
                        // persisted modes/time; transient-only entries have 0/INVALID_TIME.
                        value.putInt("flags", persisted); value.putLong("time", persisted == 0 ? Long.MIN_VALUE : entry.getLong("time")); list.add(value);
                    }
                    if (!persistedOnly) {
                        pruneDeadSharedReadGrants();
                        Set<String> sharedUris = new HashSet<>();
                        for (List<SharedReadGrant> shares
                                : new ArrayList<>(sharedReadGrants.values())) {
                            for (SharedReadGrant share : new ArrayList<>(shares)) {
                                if (share.granteePackage.equals(p.getPackageName())
                                        && PrivateDocumentGrantPolicy.matchesVirtualUid(
                                        share.userId, p.buid, share.granteeVirtualUid)
                                        && share.userId == p.userId
                                        && share.generation == p.userGeneration
                                        && !sharedUris.contains(share.uri)
                                        && hasSharedReadAccess(share.documentId, p, share.uri)
                                        && sharedUris.add(share.uri)) {
                                    Bundle value = new Bundle();
                                    value.putString("uri", share.uri);
                                    value.putInt("flags", 0);
                                    value.putLong("time", Long.MIN_VALUE);
                                    list.add(value);
                                }
                            }
                        }
                    }
                    response.putParcelableArrayList("grants", list); return response;
                }
                if (!("take".equals(operation) || "release".equals(operation)) || request == null
                        || !(BundleCompat.getValue(request, "flags") instanceof Integer)) {
                    throw new IllegalArgumentException("Invalid document grant operation");
                }
                Uri uri = BundleCompat.getParcelable(request, "uri", Uri.class);
                if (uri == null || !"content".equals(uri.getScheme()) || uri.getFragment() != null
                        || !authority().equals(uri.getAuthority())) throw new SecurityException("Not a private document URI");
                JSONObject next = new JSONObject(grants().toString()); JSONObject entry = next.optJSONObject(uri.toString());
                int flags = request.getInt("flags");
                if ((flags & ~3) != 0) throw new IllegalArgumentException("Invalid grant flags");
                if (entry == null || !belongs(entry, p)) throw new SecurityException("Document grant missing");
                int persisted = entry.optInt("persisted");
                if (persisted == 0 && (temporary.get(uri.toString()) != p || entry.optInt("offered") == 0)) {
                    throw new SecurityException("No live document grant");
                }
                if (flags == 0) {
                    // Zero modes still require an existing grant, but create no persisted
                    // permission. AOSP touches an existing persisted grant's time in memory
                    // without scheduling persistence solely for this zero-mode request.
                    if ("take".equals(operation) && persisted != 0) {
                        grants().getJSONObject(uri.toString()).put("time", System.currentTimeMillis());
                    }
                    return response;
                }
                if ("take".equals(operation)) {
                    if (!entry.optBoolean("persistable") || (entry.getInt("offered") & flags) != flags ||
                            temporary.get(uri.toString()) != p && (entry.optInt("persisted") & flags) != flags)
                        throw new SecurityException("No offered persistable permission");
                    entry.put("persisted", entry.optInt("persisted") | flags).put("time", System.currentTimeMillis());
                } else if ("release".equals(operation)) entry.put("persisted", entry.optInt("persisted") & ~flags);
                else throw new IllegalArgumentException("Unknown grant operation");
                save(next); return response;
            } catch (RuntimeException failure) { throw failure; }
            catch (Exception failure) { throw new IllegalStateException("Document operation failed", failure); }
        }
    }

    private static void grantRead(ProcessRecord grantor, Uri uri, String recipientPackage,
            int flags) throws Exception {
        if (!isLiveProcess(grantor)) throw new SecurityException("Expired document grantor");
        String id = requireSingleDocumentId(uri, grantor, flags);
        if (!hasOwnedReadGrant(grantor, id, Intent.FLAG_GRANT_READ_URI_PERMISSION)) {
            throw new SecurityException("Grantor has no current document READ permission");
        }
        File target = file(id, false);
        if (!target.isFile()) throw new SecurityException("Only a single readable file may be shared");
        if (recipientPackage == null || recipientPackage.isEmpty()
                || recipientPackage.equals(NexBoxCore.getHostPkg())) {
            throw new SecurityException("Invalid private document recipient");
        }
        ApplicationInfo recipient = BPackageManagerService.get()
                .getApplicationInfo(recipientPackage, 0, grantor.userId);
        int recipientUid = recipient == null ? -1 : recipient.uid;
        int grantorAppId = grantor.buid;
        int recipientAppId = recipientUid < 0 ? -1 : BUserHandle.getAppId(recipientUid);
        if (recipient == null || BUserHandle.getUserId(recipientUid) != grantor.userId
                || !PrivateDocumentGrantPolicy.hasDistinctInstalledRecipient(
                grantor.getPackageName(), grantorAppId, recipientPackage, recipientAppId,
                recipientUid >= android.os.Process.FIRST_APPLICATION_UID)) {
            throw new SecurityException("Private document recipient is not a distinct installed guest");
        }
        pruneDeadSharedReadGrants();
        String uriKey = uri.toString();
        List<SharedReadGrant> shares = sharedReadGrants.get(uriKey);
        if (shares == null) {
            shares = new ArrayList<>();
            sharedReadGrants.put(uriKey, shares);
        }
        for (int index = 0; index < shares.size(); index++) {
            SharedReadGrant existing = shares.get(index);
            if (existing.grantorProcess == grantor
                    && existing.granteePackage.equals(recipientPackage)
                    && existing.granteeVirtualUid == recipientUid) {
                return;
            }
        }
        if (sharedReadGrantCount() >= MAX_SHARED_READ_GRANTS) {
            if (shares.isEmpty()) sharedReadGrants.remove(uriKey);
            throw new IllegalStateException("Too many temporary private document grants");
        }
        shares.add(new SharedReadGrant(uriKey, id, grantor, recipientPackage, recipientUid));
    }

    private static String requireSingleDocumentId(Uri uri, ProcessRecord caller, int flags)
            throws Exception {
        boolean tree = uri != null && DocumentsContract.isTreeUri(uri);
        String id = null;
        boolean canonical = false;
        if (uri != null && "content".equals(uri.getScheme())
                && authority().equals(uri.getAuthority()) && !tree
                && uri.getQuery() == null && uri.getFragment() == null) {
            try {
                id = DocumentsContract.getDocumentId(uri);
                JSONObject decoded = decode(id);
                canonical = id.equals(encode(decoded))
                        && uri.equals(DocumentsContract.buildDocumentUri(authority(), id))
                        && decoded.getInt("user") == caller.userId
                        && decoded.getLong("generation") == caller.userGeneration
                        && decoded.getString("package").equals(caller.getPackageName());
            } catch (IllegalArgumentException | org.json.JSONException malformed) {
                canonical = false;
            }
        }
        if (!PrivateDocumentGrantPolicy.allowsSingleReadRequest(
                uri == null ? null : uri.getScheme(),
                uri == null ? null : uri.getAuthority(), authority(), tree,
                uri != null && uri.getQuery() != null,
                uri != null && uri.getFragment() != null, canonical, flags)
                || id == null) {
            throw new SecurityException("Only an exact single private document READ URI is supported");
        }
        return id;
    }

    private static boolean hasOwnedReadGrant(ProcessRecord owner, String id, int modes)
            throws Exception {
        JSONObject target = decode(id);
        for (String key : keys(grants())) {
            JSONObject entry = grants().getJSONObject(key);
            if (!belongs(entry, owner)) continue;
            int allowed = entry.optInt("persisted")
                    | (temporary.get(key) == owner ? entry.optInt("offered") : 0);
            if ((allowed & modes) != modes) continue;
            JSONObject base = decode(entry.getString("id"));
            if (id.equals(entry.getString("id")) || entry.optBoolean("tree")
                    && sameRoot(base, target)
                    && descendant(base.getString("path"), target.getString("path"))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isCanonicalSingleDocumentUri(Uri uri, String id) {
        try {
            return uri != null && !DocumentsContract.isTreeUri(uri)
                    && uri.getQuery() == null && uri.getFragment() == null
                    && isCanonicalSingleDocumentId(id)
                    && uri.equals(DocumentsContract.buildDocumentUri(authority(), id));
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    private static boolean hasSharedReadAccess(String id, ProcessRecord recipient,
            String expectedUri) throws Exception {
        if (!isCanonicalSingleDocumentId(id)) return false;
        String canonicalUri = DocumentsContract.buildDocumentUri(authority(), id).toString();
        if (!canonicalUri.equals(expectedUri)) return false;
        List<SharedReadGrant> shares = sharedReadGrants.get(canonicalUri);
        if (shares == null) return false;
        for (int index = shares.size() - 1; index >= 0; index--) {
            SharedReadGrant share = shares.get(index);
            if (share.userId != recipient.userId
                    || share.generation != recipient.userGeneration
                    || !share.granteePackage.equals(recipient.getPackageName())) continue;
            if (share.modeFlags != Intent.FLAG_GRANT_READ_URI_PERMISSION
                    || !share.documentId.equals(id)
                    || !PrivateDocumentGrantPolicy.matchesVirtualUid(share.userId,
                    recipient.buid, share.granteeVirtualUid)
                    || !isLiveProcess(share.grantorProcess)
                    || share.grantorProcess.userId != share.userId
                    || share.grantorProcess.userGeneration != share.generation
                    || !share.grantorProcess.getPackageName().equals(share.grantorPackage)
                    || share.grantorProcess.buid != share.grantorAppId
                    || !isInstalledGuestPackage(share.grantorPackage, share.userId,
                    share.grantorAppId)
                    || !isInstalledGuestPackage(share.granteePackage, share.userId,
                    BUserHandle.getAppId(share.granteeVirtualUid))
                    || !hasOwnedReadGrant(share.grantorProcess, id,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION)) {
                shares.remove(index);
                continue;
            }
            return true;
        }
        if (shares.isEmpty()) sharedReadGrants.remove(canonicalUri);
        return false;
    }

    private static boolean isCanonicalSingleDocumentId(String id) {
        try {
            JSONObject decoded = decode(id);
            return id != null && id.equals(encode(decoded))
                    && decoded.getInt("user") >= 0 && decoded.getLong("generation") > 0L
                    && !decoded.getString("package").isEmpty()
                    && decoded.has("root") && decoded.has("path");
        } catch (Exception malformed) {
            return false;
        }
    }

    private static boolean isInstalledGuestPackage(String packageName, int userId, int appId) {
        if (packageName == null || packageName.isEmpty()
                || packageName.equals(NexBoxCore.getHostPkg())) return false;
        ApplicationInfo info = BPackageManagerService.get()
                .getApplicationInfo(packageName, 0, userId);
        return info != null
                && BUserHandle.getAppId(info.uid) >= android.os.Process.FIRST_APPLICATION_UID
                && PrivateDocumentGrantPolicy.matchesVirtualUid(userId, appId, info.uid);
    }

    private static boolean isLiveProcess(ProcessRecord process) {
        return process != null && process.pid > 0
                && BProcessManagerService.get().findProcessByPid(process.pid) == process
                && process.bActivityThread != null
                && process.bActivityThread.asBinder().isBinderAlive()
                && currentGeneration(process.userId) == process.userGeneration;
    }

    private static long currentGeneration(int userId) {
        com.nexbox.core.core.system.user.BUserInfo user =
                BUserManagerService.get().getUserInfo(userId);
        return user == null ? 0L : user.createTime;
    }

    private static void pruneDeadSharedReadGrants() {
        Iterator<Map.Entry<String, List<SharedReadGrant>>> entries =
                sharedReadGrants.entrySet().iterator();
        while (entries.hasNext()) {
            List<SharedReadGrant> shares = entries.next().getValue();
            shares.removeIf(share -> !isLiveProcess(share.grantorProcess));
            if (shares.isEmpty()) entries.remove();
        }
    }

    private static int sharedReadGrantCount() {
        int count = 0;
        for (List<SharedReadGrant> shares : sharedReadGrants.values()) count += shares.size();
        return count;
    }

    private static final class SharedReadGrant {
        final String uri;
        final String documentId;
        final int userId;
        final long generation;
        final String grantorPackage;
        final int grantorAppId;
        final String granteePackage;
        final int granteeVirtualUid;
        final int modeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION;
        final ProcessRecord grantorProcess;

        SharedReadGrant(String uri, String documentId, ProcessRecord grantor,
                String granteePackage, int granteeVirtualUid) {
            this.uri = uri;
            this.documentId = documentId;
            userId = grantor.userId;
            generation = grantor.userGeneration;
            grantorPackage = grantor.getPackageName();
            grantorAppId = grantor.buid;
            this.granteePackage = granteePackage;
            this.granteeVirtualUid = granteeVirtualUid;
            grantorProcess = grantor;
        }
    }

    private static boolean belongs(JSONObject e, ProcessRecord p) throws Exception {
        return e.getInt("user") == p.userId && e.getLong("generation") == p.userGeneration && e.getString("package").equals(p.getPackageName());
    }

    private static boolean checkUri(ProcessRecord caller, Uri uri, int modes, boolean full) throws Exception {
        if (uri == null || !"content".equals(uri.getScheme()) || uri.getFragment() != null
                || modes == 0 || (modes & ~3) != 0) return false;
        // The existing gallery policy exposes this shared container library to live guests.
        // It does not authorize the phone's MediaStore or another provider with a similar path.
        if (NexBoxMediaContract.isSupportedCollectionUri(uri)) return full;
        if (!authority().equals(uri.getAuthority())) {
            android.content.pm.ProviderInfo provider = BPackageManagerService.get()
                    .resolveContentProvider(uri.getAuthority(), 0, caller.userId);
            // General access does not invent an explicit URI grant. Full checks additionally
            // honor the same enabled/exported/read/write/path policy as observer routing.
            return full && com.nexbox.core.core.system.am.VirtualProviderAccess.canAccess(caller, provider, uri, modes);
        }
        final String id;
        try {
            id = DocumentsContract.isTreeUri(uri) && uri.getPathSegments().size() == 2
                    ? DocumentsContract.getTreeDocumentId(uri) : DocumentsContract.getDocumentId(uri);
            JSONObject target = decode(id);
            if (target.getInt("user") != caller.userId || target.getLong("generation") != caller.userGeneration) return false;
        } catch (IllegalArgumentException | org.json.JSONException malformedUri) {
            return false;
        }
        if (hasOwnedReadGrant(caller, id, modes)) return true;
        return modes == Intent.FLAG_GRANT_READ_URI_PERMISSION
                && isCanonicalSingleDocumentUri(uri, id)
                && hasSharedReadAccess(id, caller, uri.toString());
    }
    private static Bundle session(String token) {
        XposedCallerGuard.enforceHostManager();
        Bundle s = sessions.get(token);
        if (s == null || SystemClock.elapsedRealtime() - s.getLong("created") > 30 * 60_000) throw new SecurityException("File picker expired");
        com.nexbox.core.core.system.user.BUserInfo u = BUserManagerService.get().getUserInfo(s.getInt("user"));
        if (u == null || u.createTime != s.getLong("generation") ||
                BPackageManagerService.get().getPackageInfo(s.getString("package"), 0, u.id) == null) throw new SecurityException("File picker owner removed");
        return s;
    }
    public static Bundle picker(String action, String token, Bundle request) {
        synchronized (lock()) {
            try {
                Bundle s = session(token); Bundle result = new Bundle();
                Intent original = BundleCompat.getParcelable(s, "intent", Intent.class);
                Intent intent = Intent.ACTION_CHOOSER.equals(original.getAction()) ? BundleCompat.getParcelable(original, Intent.EXTRA_INTENT, Intent.class) : original;
                if ("info".equals(action)) {
                    result.putParcelable("intent", original);
                    ArrayList<Bundle> candidates = candidates(s, original);
                    s.putParcelableArrayList("candidates", candidates);
                    result.putParcelableArrayList("candidates", candidates); return result;
                }
                if ("candidate".equals(action)) {
                    ArrayList<?> candidates = BundleCompat.getParcelableArrayList(s, "candidates");
                    int index = request.getInt("index", -1);
                    if (candidates == null || index < 0 || index >= candidates.size()) throw new SecurityException("Unknown picker candidate");
                    Bundle candidate = Bundle.class.cast(candidates.get(index));
                    Intent chosen = BundleCompat.getParcelable(candidate, "intent", Intent.class);
                    android.content.pm.ResolveInfo resolved = BPackageManagerService.get().resolveActivity(chosen, 0, chosen.getType(), s.getInt("user"));
                    if (resolved == null || resolved.activityInfo == null || !com.nexbox.core.core.system.am.BActivityManagerService.get().canAccessPendingComponent(s.getString("package"), resolved.activityInfo, resolved.activityInfo.permission, s.getInt("user"))) throw new SecurityException("Picker candidate changed");
                    result.putParcelable("launch", com.nexbox.core.core.system.am.BActivityManagerService.get().prepareDocumentCandidate(new Intent(chosen), s.getInt("user")));
                    return result;
                }
                if ("close".equals(action)) { sessions.remove(token); return result; }
                String id = request == null ? null : request.getString("id");
                if ("list".equals(action)) {
                    ArrayList<Bundle> entries = new ArrayList<>();
                    if (id == null) for (String root : new String[]{"documents", "downloads", "images", "videos", "app"}) {
                        String doc = id(s, root, ""); file(doc, true); entries.add(describe(doc, root));
                    } else {
                        ownSession(id, s); File parent = file(id, false);
                        File[] files = parent.listFiles(); if (files == null) throw new IllegalStateException("Cannot list directory");
                        Arrays.sort(files, Comparator.comparing((File f) -> !f.isDirectory()).thenComparing(File::getName, String.CASE_INSENSITIVE_ORDER));
                        JSONObject parts = decode(id);
                        for (File child : files) {
                            if (Files.isSymbolicLink(child.toPath())) continue;
                            String path = parts.getString("path");
                            String childId = id(s, parts.getString("root"), path.isEmpty() ? child.getName() : path + "/" + child.getName());
                            if (child.isDirectory() || accepts(intent, mime(child))) entries.add(describe(childId, child.getName()));
                        }
                    }
                    result.putParcelableArrayList("entries", entries); return result;
                }
                if ("choose".equals(action)) {
                    ArrayList<String> selected = request.getStringArrayList("ids");
                    boolean tree = Intent.ACTION_OPEN_DOCUMENT_TREE.equals(intent.getAction());
                    boolean create = Intent.ACTION_CREATE_DOCUMENT.equals(intent.getAction());
                    boolean persistable = tree || create || Intent.ACTION_OPEN_DOCUMENT.equals(intent.getAction());
                    if (selected == null || selected.isEmpty() || selected.size() > 100 ||
                            selected.size() > 1 && (tree || create || !intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))) throw new IllegalArgumentException("Invalid selection");
                    ArrayList<Uri> uris = new ArrayList<>(); ArrayList<String> types = new ArrayList<>(); int returnedModes = 3;
                    JSONObject next = new JSONObject(grants().toString());
                    for (String selectedId : selected) {
                        ownSession(selectedId, s); File selectedFile = file(selectedId, false);
                        if (create) {
                            if (!selectedFile.isDirectory()) throw new IllegalArgumentException("Choose a directory");
                            String name = request.getString("name", intent.getStringExtra(Intent.EXTRA_TITLE));
                            validateName(name);
                            String extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(intent.getType());
                            if (extension != null && !name.toLowerCase(Locale.ROOT).endsWith("." + extension)) name += "." + extension;
                            File child = new File(selectedFile, name);
                            if (!child.createNewFile()) throw new IllegalArgumentException("File already exists");
                            JSONObject parts = decode(selectedId); String parent = parts.getString("path");
                            selectedId = id(s, parts.getString("root"), parent.isEmpty() ? name : parent + "/" + name); selectedFile = child;
                        }
                        if (tree != selectedFile.isDirectory() || !selectedFile.canRead() || !tree && !accepts(intent, mime(selectedFile))) throw new IllegalArgumentException("File is not selectable");
                        Uri uri = tree ? DocumentsContract.buildTreeDocumentUri(authority(), selectedId) : DocumentsContract.buildDocumentUri(authority(), selectedId);
                        int flags = persistable && selectedFile.canWrite() ? 3 : 1; returnedModes &= flags;
                        JSONObject entry = next.optJSONObject(uri.toString()); if (entry == null) entry = new JSONObject();
                        entry.put("user", s.getInt("user")).put("generation", s.getLong("generation")).put("package", s.getString("package"))
                                .put("id", selectedId).put("uri", uri.toString()).put("tree", tree).put("offered", flags).put("persistable", persistable);
                        // Transient grants are tied to the live selecting app process; persisted grants survive it.
                        ProcessRecord process = com.nexbox.core.core.system.BProcessManagerService.get().findProcessByPid(s.getInt("pid"));
                        if (process == null || process != s.getBinder("process")) throw new SecurityException("Selecting process exited");
                        temporary.put(uri.toString(), process);
                        next.put(uri.toString(), entry); uris.add(uri); types.add(tree ? DocumentsContract.Document.MIME_TYPE_DIR : mime(selectedFile));
                    }
                    save(next);
                    Intent output = new Intent().setDataAndType(uris.get(0), new HashSet<>(types).size() == 1 ? types.get(0) : "*/*");
                    output.setClipData(new ClipData(new ClipDescription("", types.toArray(new String[0])), new ClipData.Item(uris.get(0))));
                    for (int i = 1; i < uris.size(); i++) output.getClipData().addItem(new ClipData.Item(uris.get(i)));
                    output.addFlags(returnedModes | (persistable ? Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION : 0) | (tree ? Intent.FLAG_GRANT_PREFIX_URI_PERMISSION : 0));
                    result.putParcelable("result", output); sessions.remove(token); return result;
                }
                throw new IllegalArgumentException("Unknown picker action");
            } catch (RuntimeException failure) { throw failure; }
            catch (Exception failure) { throw new IllegalStateException("Private file selection failed", failure); }
        }
    }
    private static ArrayList<Bundle> candidates(Bundle session, Intent original) throws Exception {
        ArrayList<Intent> requests = new ArrayList<>();
        Intent primary = Intent.ACTION_CHOOSER.equals(original.getAction()) ? BundleCompat.getParcelable(original, Intent.EXTRA_INTENT, Intent.class) : original;
        if (primary != null) requests.add(primary);
        android.os.Parcelable[] initial = BundleCompat.getParcelableArray(original, Intent.EXTRA_INITIAL_INTENTS);
        if (initial != null) for (android.os.Parcelable value : initial) if (value instanceof Intent && requests.size() < 32) requests.add((Intent) value);
        android.os.Parcelable[] alternatives = BundleCompat.getParcelableArray(original, Intent.EXTRA_ALTERNATE_INTENTS);
        if (alternatives != null) for (android.os.Parcelable value : alternatives) if (value instanceof Intent && requests.size() < 32) requests.add((Intent) value);
        Set<android.content.ComponentName> excluded = new HashSet<>();
        android.os.Parcelable[] exclusions = BundleCompat.getParcelableArray(original, Intent.EXTRA_EXCLUDE_COMPONENTS);
        if (exclusions != null) for (android.os.Parcelable value : exclusions) if (value instanceof android.content.ComponentName) excluded.add((android.content.ComponentName) value);
        ArrayList<Bundle> result = new ArrayList<>();
        for (Intent request : requests) {
            java.util.List<android.content.pm.ResolveInfo> resolved = BPackageManagerService.get().queryIntentActivities(request, 0, request.getType(), session.getInt("user"));
            if (resolved == null) continue;
            for (android.content.pm.ResolveInfo info : resolved) {
                android.content.pm.ActivityInfo activity = info.activityInfo;
                if (activity == null || !activity.enabled || !com.nexbox.core.core.system.am.BActivityManagerService.get().canAccessPendingComponent(session.getString("package"), activity, activity.permission, session.getInt("user"))) continue;
                if (excluded.contains(new android.content.ComponentName(activity.packageName, activity.name))) continue;
                Intent candidate = new Intent(request).setComponent(new android.content.ComponentName(activity.packageName, activity.name));
                Bundle item = new Bundle(); item.putString("name", activity.packageName); item.putParcelable("intent", candidate); result.add(item);
            }
        }
        return result;
    }
    private static void ownSession(String id, Bundle s) throws Exception {
        JSONObject p = decode(id);
        if (p.getInt("user") != s.getInt("user") || p.getLong("generation") != s.getLong("generation") || !p.getString("package").equals(s.getString("package"))) throw new SecurityException("Document owner mismatch");
    }
    static File authorized(String id, int flags) throws Exception {
        synchronized (lock()) {
            ProcessRecord p = caller(); JSONObject target = decode(id);
            if (target.getInt("user") != p.userId
                    || target.getLong("generation") != p.userGeneration) {
                throw new SecurityException("Document belongs to another user lifetime");
            }
            if (hasOwnedReadGrant(p, id, flags)
                    || flags == Intent.FLAG_GRANT_READ_URI_PERMISSION
                    && hasSharedReadAccess(id, p,
                    DocumentsContract.buildDocumentUri(authority(), id).toString())) {
                return file(id, false);
            }
            throw new SecurityException("No document permission");
        }
    }

    static boolean canWrite(String id) {
        synchronized (lock()) {
            try {
                return hasOwnedReadGrant(caller(), id,
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception notGranted) {
                return false;
            }
        }
    }
    private static boolean sameRoot(JSONObject a, JSONObject b) throws Exception {
        return a.getInt("user") == b.getInt("user") && a.getLong("generation") == b.getLong("generation") && a.getString("package").equals(b.getString("package")) && a.getString("root").equals(b.getString("root"));
    }
    static boolean descendant(String parent, String child) { return parent.isEmpty() || child.startsWith(parent + "/"); }
    static JSONObject decode(String id) throws Exception { return new JSONObject(new String(Base64.decode(id, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING), StandardCharsets.UTF_8)); }
    static String encode(JSONObject data) { return Base64.encodeToString(data.toString().getBytes(StandardCharsets.UTF_8), Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING); }
    private static String id(Bundle s, String root, String path) throws Exception { return encode(new JSONObject().put("user", s.getInt("user")).put("generation", s.getLong("generation")).put("package", s.getString("package")).put("root", root).put("path", path)); }
    static File file(String id, boolean createRoot) throws Exception {
        JSONObject p = decode(id); File root;
        switch (p.getString("root")) {
            case "documents": root = new File(BEnvironment.getExternalUserDir(p.getInt("user")), "Documents"); break;
            case "downloads": root = NexBoxMediaStore.getDownloadsRoot(); break;
            case "images": root = NexBoxMediaStore.getImagesRoot(p.getInt("user")); break;
            case "videos": root = NexBoxMediaStore.getVideosRoot(p.getInt("user")); break;
            case "app": root = BEnvironment.getDataFilesDir(p.getString("package"), p.getInt("user")); break;
            default: throw new SecurityException("Unknown document root");
        }
        // Android may alias /data/user/0 to /data/data. Resolve the host-owned anchor once,
        // then reject links introduced below that anchor instead of rejecting the OS alias.
        File anchor = "documents".equals(p.getString("root")) ? BEnvironment.getExternalVirtualRoot() : BEnvironment.getVirtualRoot();
        java.nio.file.Path relative = anchor.toPath().toAbsolutePath().normalize().relativize(root.toPath().toAbsolutePath().normalize());
        if (relative.startsWith("..")) throw new SecurityException("Document root escapes container");
        root = new File(anchor.getCanonicalFile(), relative.toString());
        if (!root.getCanonicalPath().equals(root.getAbsolutePath())) throw new SecurityException("Linked document root");
        if (createRoot && !root.isDirectory() && !root.mkdirs()) throw new IllegalStateException("Cannot create document root");
        String path = p.getString("path");
        if (path.startsWith("/") || path.contains("\\") || Arrays.asList(path.split("/")).contains("..")) throw new SecurityException("Invalid document path");
        File target = path.isEmpty() ? root : new File(root, path);
        if (!target.getCanonicalPath().equals(target.getAbsolutePath()) || !root.getCanonicalPath().equals(root.getAbsolutePath()) ||
                !(target.equals(root) || target.getCanonicalPath().startsWith(root.getCanonicalPath() + File.separator))) throw new SecurityException("Document path escapes root");
        return target;
    }
    static String mime(File f) {
        if (f.isDirectory()) return DocumentsContract.Document.MIME_TYPE_DIR;
        String name = f.getName(); String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext); return mime == null ? "application/octet-stream" : mime;
    }
    private static boolean accepts(Intent request, String mime) {
        if (Intent.ACTION_OPEN_DOCUMENT_TREE.equals(request.getAction())) return true;
        String base = request.getType() == null ? "*/*" : request.getType();
        if (!IntentFilterMime.matches(base, mime)) return false;
        String[] extras = request.getStringArrayExtra(Intent.EXTRA_MIME_TYPES);
        return extras == null || extras.length == 0 || Arrays.stream(extras).anyMatch(type -> IntentFilterMime.matches(type, mime));
    }
    static void validateName(String name) { if (name == null || name.isEmpty() || name.equals(".") || name.equals("..") || name.contains("/") || name.contains("\\") || name.indexOf(0) >= 0) throw new IllegalArgumentException("Invalid file name"); }
    private static Bundle describe(String id, String label) throws Exception { File f = file(id, false); Bundle b = new Bundle(); b.putString("id", id); b.putString("name", label); b.putBoolean("directory", f.isDirectory()); return b; }
    private static ArrayList<String> keys(JSONObject o) { ArrayList<String> list = new ArrayList<>(); o.keys().forEachRemaining(list::add); return list; }
    public static void removeOwner(int user, String pkg) {
        synchronized (lock()) {
            try {
                JSONObject next = new JSONObject(grants().toString());
                for (String key : keys(grants())) {
                    JSONObject entry = grants().getJSONObject(key); if (entry.getInt("user") == user && (pkg == null || pkg.equals(entry.getString("package")))) { next.remove(key); temporary.remove(key); }
                }
                save(next);
                sessions.values().removeIf(s -> s.getInt("user") == user && (pkg == null || pkg.equals(s.getString("package"))));
                int removedSharedReadGrants = 0;
                Iterator<Map.Entry<String, List<SharedReadGrant>>> entries =
                        sharedReadGrants.entrySet().iterator();
                while (entries.hasNext()) {
                    List<SharedReadGrant> shares = entries.next().getValue();
                    Iterator<SharedReadGrant> shareIterator = shares.iterator();
                    while (shareIterator.hasNext()) {
                        SharedReadGrant share = shareIterator.next();
                        if (PrivateDocumentGrantPolicy.matchesSharedGrantCleanup(
                                share.userId, share.grantorPackage, share.granteePackage,
                                user, pkg)) {
                            shareIterator.remove();
                            removedSharedReadGrants++;
                        }
                    }
                    if (shares.isEmpty()) entries.remove();
                }
                if (removedSharedReadGrants > 0) {
                    com.nexbox.core.utils.Slog.i("UriPermission",
                            "action=privateDocumentOwnerCleanup stage=completed userId=" + user
                                    + " sharedReadGrantsRemoved=" + removedSharedReadGrants);
                }
            } catch (Exception e) {
                com.nexbox.core.utils.Slog.w("UriPermission",
                        "action=privateDocumentOwnerCleanup stage=failed userId=" + user
                                + " reason=" + e.getClass().getSimpleName());
                throw new IllegalStateException("Could not clean document grants", e);
            }
        }
    }
    private static final class IntentFilterMime {
        static boolean matches(String filter, String mime) { return filter != null && (filter.equals("*/*") || filter.equals(mime) || filter.endsWith("/*") && mime.startsWith(filter.substring(0, filter.length() - 1))); }
    }
}
