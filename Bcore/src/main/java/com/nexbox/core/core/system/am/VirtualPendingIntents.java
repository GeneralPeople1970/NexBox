package com.nexbox.core.core.system.am;

import android.app.PendingIntent;
import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcelable;
import android.os.SystemClock;
import android.util.AtomicFile;
import com.nexbox.core.NexBoxCore;
import com.nexbox.core.core.env.BEnvironment;
import com.nexbox.core.core.system.ProcessRecord;
import com.nexbox.core.core.system.pm.BPackageManagerService;
import com.nexbox.core.core.system.user.BUserManagerService;
import com.nexbox.core.core.system.xposed.XposedCallerGuard;
import com.nexbox.core.fake.service.GuestHostActivityUriGrantPolicy;
import com.nexbox.core.fake.service.ServiceContractDiagnostics;
import com.nexbox.core.proxy.PendingDispatchActivity;
import com.nexbox.core.proxy.PendingDispatchReceiver;
import com.nexbox.core.proxy.PendingDispatchService;
import com.nexbox.core.utils.compat.BundleCompat;
import com.nexbox.core.utils.compat.PendingIntentCompat;
import com.nexbox.core.utils.compat.PendingIntentDispatch;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.lang.ref.WeakReference;

/** Core-process registry. Persistent OS tokens carry no unvalidated guest routing extras. */
public final class VirtualPendingIntents {
    private static final int MAX_RUNTIME_PAYLOADS = 512;
    private static final int MAX_RUNTIME_BYTES = 8 * 1024 * 1024;
    private static final int MAX_OBSERVED_TOKENS = 1024;
    private static JSONObject records;
    private static JSONObject informationRecords;
    private static long registryVersion;
    private static final Map<String, PendingIntentPayload> runtimePayloads = new HashMap<>();
    // Weak keys cannot keep otherwise unreferenced OS PendingIntents alive. Active entries are
    // not truncated; only diagnostic retirement history and negative lookups have a bound.
    private static final WeakHashMap<IBinder, ObservedToken> activeTokens = new WeakHashMap<>();
    private static final BoundedWeakTokens<ObservedToken> retiredTokens = new BoundedWeakTokens<>();
    // Recent confirmed cancellations are functional receipts, not GC-sensitive diagnostic history.
    // Only cancelled capabilities are retained; the bound never keeps active OS work alive.
    private static final LinkedHashMap<IBinder, ObservedToken> confirmedCancellations = new LinkedHashMap<>();
    private static final BoundedWeakTokens<Long> unregisteredTokens = new BoundedWeakTokens<>();
    private static long nextHistoryWarning;
    private static long lookupLogWindow;
    private static int lookupLogCount;
    private static final AtomicFile file = new AtomicFile(new File(BEnvironment.getSystemDir(), "pending-intents.json"));
    private VirtualPendingIntents() { }
    private static Object lock() { return BPackageManagerService.get().getLifecycleLock(); }
    private static JSONObject records() throws Exception {
        if (records == null) {
            JSONObject loaded = readStoredRecords();
            JSONObject next = null;
            for (String id : keys(loaded)) {
                JSONObject entry = loaded.getJSONObject(id);
                String runtimeId = entry.optString("runtimePayload", "");
                if (!runtimeId.isEmpty() && !runtimePayloads.containsKey(runtimeId)) {
                    // A core restart also ends its account sessions. Never restore a token
                    // whose original callback objects no longer exist in this process.
                    PendingIntent pending = token(id, entry, PendingIntent.FLAG_NO_CREATE);
                    rememberToken(id, entry, pending, true);
                    if (pending != null) pending.cancel();
                    if (next == null) next = copyObject(loaded);
                    next.remove(id);
                }
            }
            if (next != null) save(next);
            else { records = loaded; informationRecords = loaded; registryVersion++; }
        }
        return records;
    }
    private static void save(JSONObject next) throws Exception {
        Set<String> retained = new HashSet<>();
        for (String id : keys(next)) {
            String runtimeId = next.getJSONObject(id).optString("runtimePayload", "");
            if (!runtimeId.isEmpty()) retained.add(runtimeId);
        }
        FileOutputStream output = null;
        try {
            byte[] contents = next.toString().getBytes(StandardCharsets.UTF_8);
            output = file.startWrite();
            output.write(contents);
            output.getFD().sync();
            FileOutputStream committing = output;
            output = null;
            file.finishWrite(committing);
            if (!Arrays.equals(contents, file.readFully())
                    || !PendingIntentStoreRecovery.isDefinitelyAbsent(backupFile(), pendingFile())) {
                throw new IOException("PendingIntent registry commit could not be confirmed");
            }
            records = next; informationRecords = next; registryVersion++;
            runtimePayloads.keySet().retainAll(retained);
        } catch (Exception failure) {
            if (output != null) file.failWrite(output);
            records = null; informationRecords = null; registryVersion++;
            throw failure;
        }
    }
    private static boolean current(JSONObject e) throws Exception {
        int user = e.getInt("user");
        com.nexbox.core.core.system.user.BUserInfo info = BUserManagerService.get().getUserInfo(user);
        return info != null && info.createTime == e.getLong("generation") &&
                BPackageManagerService.get().getPackageInfo(e.getString("package"), 0, user) != null;
    }
    private static boolean owned(JSONObject e, ProcessRecord caller) throws Exception {
        return e.getInt("user") == caller.userId && e.getLong("generation") == caller.userGeneration
                && e.getString("package").equals(caller.getPackageName()) && current(e);
    }

    static boolean ownsActiveToken(IBinder target, ProcessRecord caller) throws Exception {
        if (target == null || caller == null) return false;
        synchronized (lock()) {
            ObservedToken observed = activeTokens.get(target);
            JSONObject snapshot = infoRecords();
            if (observed != null && observed.user == caller.userId
                    && observed.generation == caller.userGeneration) {
                JSONObject entry = snapshot.optJSONObject(observed.id);
                if (entry != null && owned(entry, caller)
                        && matchesToken(target, observed.id, entry)) return true;
            }
            for (String id : keys(snapshot)) {
                JSONObject entry = snapshot.getJSONObject(id);
                if (owned(entry, caller) && matchesToken(target, id, entry)) return true;
            }
            return false;
        }
    }

    static boolean isCurrentTokenForOwner(IBinder target, int userId, long generation,
            String packageName) throws Exception {
        if (target == null || userId < 0 || generation <= 0L || packageName == null) return false;
        synchronized (lock()) {
            JSONObject snapshot = infoRecords();
            ObservedToken observed = activeTokens.get(target);
            if (observed != null) {
                JSONObject entry = snapshot.optJSONObject(observed.id);
                if (entry != null && PendingIntentRegistryPolicy.matchesVirtualOwner(packageName,
                        userId, generation, entry.optString("package", ""), entry.optInt("user", -1),
                        entry.optLong("generation", 0L)) && current(entry)
                        && matchesToken(target, observed.id, entry)) return true;
            }
            for (String id : keys(snapshot)) {
                JSONObject entry = snapshot.getJSONObject(id);
                if (PendingIntentRegistryPolicy.matchesVirtualOwner(packageName, userId, generation,
                        entry.getString("package"), entry.getInt("user"), entry.getLong("generation"))
                        && current(entry) && matchesToken(target, id, entry)) return true;
            }
            return false;
        }
    }

    private static Bundle cancel(IBinder target, ProcessRecord caller) throws Exception {
        if (target == null) throw new IllegalArgumentException("Missing PendingIntent token");
        ObservedToken retired = confirmedCancellations.get(target);
        if (retired == null) retired = retiredTokens.get(target);
        if (retired != null) {
            if ("cancelled_virtual".equals(retiredInfo(retired, caller).getString("classification"))) {
                Bundle result = new Bundle();
                result.putBoolean("cancelled", true);
                return result;
            }
            throw new SecurityException("PendingIntent belongs to a retired virtual lifetime");
        }
        JSONObject snapshot = records();
        for (String id : keys(snapshot)) {
            JSONObject entry = snapshot.getJSONObject(id);
            PendingIntent pending = token(id, entry, PendingIntent.FLAG_NO_CREATE);
            if (pending == null
                    || !target.equals(PendingIntentCompat.getSender(pending).asBinder())) continue;
            if (!PendingIntentRegistryPolicy.matchesVirtualOwner(caller.getPackageName(),
                    caller.userId, caller.userGeneration, entry.getString("package"),
                    entry.getInt("user"), entry.getLong("generation"))) {
                throw new SecurityException("PendingIntent belongs to another guest owner");
            }
            if (!current(entry)) throw new SecurityException("PendingIntent owner lifetime has expired");
            JSONObject next = copyObject(snapshot);
            next.remove(id);
            save(next);
            rememberToken(id, entry, pending, true);
            retireObserved(id);
            BActivityManagerService.get().removeIntentSenderRecord(target, caller.userId);
            try {
                pending.cancel();
                markCancelled(target);
            } catch (RuntimeException failure) {
                com.nexbox.core.utils.Slog.w("PendingIntent", "action=cancel stage=platformCancelFailed"
                        + " reason=" + failure.getClass().getSimpleName() + " routingRecordRemoved=true");
                throw new IllegalStateException(
                        "PendingIntent routing was removed but platform cancellation failed", failure);
            }
            Bundle result = new Bundle();
            result.putBoolean("cancelled", true);
            return result;
        }
        Bundle result = new Bundle();
        result.putString("classification", "unregistered");
        return result;
    }

    private static boolean matchesToken(IBinder target, String id, JSONObject entry) throws Exception {
        PendingIntent pending = token(id, entry, PendingIntent.FLAG_NO_CREATE);
        return pending != null && target.equals(PendingIntentCompat.getSender(pending).asBinder());
    }

    public static Bundle operation(String action, Bundle request) {
        if ("infoCaller".equals(action)) {
            synchronized (lock()) {
                try {
                    requireInfoCaller(null);
                    Bundle result = new Bundle(); result.putBoolean("callerValidated", true); return result;
                } catch (RuntimeException failure) { throw failure; }
                catch (Exception failure) { throw new IllegalStateException("PendingIntent caller verification failed", failure); }
            }
        }
        if ("info".equals(action)) return queryInfo(request);
        synchronized (lock()) {
            try {
                ProcessRecord caller = XposedCallerGuard.requireGuest();
                com.nexbox.core.core.system.user.BUserInfo user = BUserManagerService.get().getUserInfo(caller.userId);
                if (user == null || user.createTime != caller.userGeneration || caller.bActivityThread == null
                        || !caller.bActivityThread.asBinder().isBinderAlive()) throw new SecurityException("Expired PendingIntent caller");
                Bundle result = new Bundle();
                if ("cancel".equals(action)) {
                    return cancel(request == null ? null : request.getBinder("target"), caller);
                }
                if ("validate".equals(action)) {
                    PendingIntent candidate = BundleCompat.getParcelable(request, "pending", PendingIntent.class);
                    for (String id : keys(records())) {
                        JSONObject e = records().getJSONObject(id);
                        if (owned(e, caller) && candidate != null && candidate.equals(token(id, e, PendingIntent.FLAG_NO_CREATE))) {
                            result.putBoolean("valid", true); return result;
                        }
                    }
                    throw new SecurityException("PendingIntent is not owned by this app lifetime");
                }
                if (!"create".equals(action)) throw new IllegalArgumentException("Unknown PendingIntent operation");
                int type = request.getInt("type"), flags = request.getInt("flags");
                if (type == 5) throw new UnsupportedOperationException("Foreground-service PendingIntents require foreground service lifecycle support");
                if (type != 1 && type != 2 && type != 4) throw new UnsupportedOperationException("Unsupported sender type");
                Parcelable[] intents = BundleCompat.getParcelableArray(request, "intents");
                if (intents == null || intents.length == 0 || intents.length > 32) throw new IllegalArgumentException("Missing intents");
                if (GuestHostActivityUriGrantPolicy.rejectsActivityPendingIntentUriGrant(type, intents)) {
                    ServiceContractDiagnostics.record("PendingIntent", "getIntentSender",
                            "rejected", "guest_activity_pending_intent_uri_grant_unavailable");
                    throw new SecurityException("Activity PendingIntent URI grants are unsupported");
                }
                String[] types = request.getStringArray("types");
                Intent last = (Intent) intents[intents.length - 1];
                if (last == null) throw new IllegalArgumentException("Missing intent");
                String resolved = types == null || types.length == 0 ? last.getType() : types[types.length - 1];
                String key = last.cloneFilter().toUri(0) + "|" + resolved + "|" + type + "|" + request.getInt("requestCode")
                        + "|" + (flags & (PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_MUTABLE));
                String id = null; JSONObject entry = null;
                PendingIntent selectedToken = null;
                JSONObject before = records();
                ArrayList<String> staleIds = new ArrayList<>();
                for (String existing : keys(before)) {
                    JSONObject saved = before.getJSONObject(existing);
                    if (!owned(saved, caller) || !key.equals(saved.getString("key"))) continue;
                    PendingIntent candidate = token(existing, saved, PendingIntent.FLAG_NO_CREATE);
                    if (candidate == null) {
                        if (!PendingIntentRegistryPolicy.preserveMissingRoute(saved.getInt("flags"))) {
                            staleIds.add(existing);
                        }
                        continue;
                    }
                    id = existing;
                    entry = saved;
                    selectedToken = candidate;
                    break;
                }
                if (!staleIds.isEmpty()) {
                    JSONObject next = copyObject(before);
                    for (String staleId : staleIds) next.remove(staleId);
                    save(next);
                    before = next;
                }

                PendingIntentRegistryPolicy.ExistingTokenAction tokenAction = entry == null
                        ? null : PendingIntentRegistryPolicy.existingTokenAction(flags);
                if (tokenAction == PendingIntentRegistryPolicy.ExistingTokenAction.RETURN_EXISTING) {
                    PendingIntent currentToken = token(id, entry, PendingIntent.FLAG_NO_CREATE);
                    if (currentToken != null) {
                        rememberToken(id, entry, currentToken, false);
                        result.putParcelable("pending", currentToken);
                        return result;
                    }
                    if ((flags & PendingIntent.FLAG_NO_CREATE) != 0) {
                        if (!PendingIntentRegistryPolicy.preserveMissingRoute(entry.getInt("flags"))) {
                            JSONObject next = copyObject(before);
                            next.remove(id);
                            save(next);
                        }
                        return result;
                    }
                    if (!PendingIntentRegistryPolicy.preserveMissingRoute(entry.getInt("flags"))) {
                        before = copyObject(before);
                        before.remove(id);
                    }
                    id = null;
                    entry = null;
                    selectedToken = null;
                    tokenAction = null;
                }
                if (tokenAction == PendingIntentRegistryPolicy.ExistingTokenAction.CANCEL_AND_RETURN_NULL) {
                    rememberToken(id, entry, selectedToken, true);
                    retireObserved(id);
                    if (selectedToken != null) {
                        selectedToken.cancel();
                        markCancelled(PendingIntentCompat.getSender(selectedToken).asBinder());
                    }
                    if (!PendingIntentRegistryPolicy.preserveMissingRoute(entry.getInt("flags"))) {
                        JSONObject next = copyObject(before);
                        next.remove(id);
                        save(next);
                    }
                    return result;
                }

                if (entry == null && (flags & PendingIntent.FLAG_NO_CREATE) != 0) return result;

                if (entry == null || tokenAction == PendingIntentRegistryPolicy.ExistingTokenAction.UPDATE_EXISTING
                        || tokenAction == PendingIntentRegistryPolicy.ExistingTokenAction.CANCEL_AND_CREATE) {
                    PendingIntentPayload payload = PendingIntentPayload.capture(request);
                    boolean preserveOldRoute = tokenAction == PendingIntentRegistryPolicy.ExistingTokenAction.CANCEL_AND_CREATE
                            && PendingIntentRegistryPolicy.preserveMissingRoute(entry.getInt("flags"));
                    checkRuntimeCapacity(payload, preserveOldRoute ? null : entry);

                    if (tokenAction == PendingIntentRegistryPolicy.ExistingTokenAction.UPDATE_EXISTING) {
                        PendingIntent updated = token(id, entry,
                                (flags & ~PendingIntent.FLAG_CANCEL_CURRENT) | PendingIntent.FLAG_NO_CREATE);
                        if (updated == null) {
                            selectedToken = null;
                            if ((flags & PendingIntent.FLAG_NO_CREATE) != 0) {
                                if (!PendingIntentRegistryPolicy.preserveMissingRoute(entry.getInt("flags"))) {
                                    JSONObject next = copyObject(before);
                                    next.remove(id);
                                    save(next);
                                }
                                return result;
                            }
                            JSONObject next = copyObject(before);
                            if (!PendingIntentRegistryPolicy.preserveMissingRoute(entry.getInt("flags"))) {
                                next.remove(id);
                            }
                            before = next;
                            checkRuntimeCapacity(payload,
                                    PendingIntentRegistryPolicy.preserveMissingRoute(entry.getInt("flags"))
                                            ? null : entry);
                            id = null;
                            entry = null;
                        } else {
                            selectedToken = updated;
                        }
                    }

                    if (tokenAction == PendingIntentRegistryPolicy.ExistingTokenAction.CANCEL_AND_CREATE) {
                        rememberToken(id, entry, selectedToken, true);
                        retireObserved(id);
                        if (selectedToken != null) {
                            selectedToken.cancel();
                            markCancelled(PendingIntentCompat.getSender(selectedToken).asBinder());
                        }
                        if (!preserveOldRoute) {
                            before = copyObject(before);
                            before.remove(id);
                        }
                        id = null;
                        entry = null;
                    }

                    if (entry == null || tokenAction == PendingIntentRegistryPolicy.ExistingTokenAction.UPDATE_EXISTING) {
                        JSONObject next = copyObject(before);
                        if (entry == null) { id = UUID.randomUUID().toString(); entry = new JSONObject(); }
                        else entry = copyObject(entry);
                        entry.put("user", caller.userId).put("generation", caller.userGeneration).put("package", caller.getPackageName())
                                .put("type", type).put("flags", flags).put("key", key)
                                .put("payload", payload.encoded).put("runtimePayload", payload.runtimeId);
                        next.put(id, entry); save(next);
                        if (payload.runtimeId != null) runtimePayloads.put(payload.runtimeId, payload);
                    }
                }
                PendingIntent pending = tokenAction == PendingIntentRegistryPolicy.ExistingTokenAction.UPDATE_EXISTING
                        && selectedToken != null ? selectedToken
                        : token(id, entry, flags & ~PendingIntent.FLAG_CANCEL_CURRENT);
                if (pending == null) throw new IllegalStateException("Could not create the virtual PendingIntent");
                rememberToken(id, entry, pending, false);
                result.putParcelable("pending", pending);
                return result;
            } catch (SecurityException | IllegalArgumentException | IllegalStateException | UnsupportedOperationException failure) { throw failure; }
            catch (Exception failure) { throw new IllegalStateException("PendingIntent registry failed", failure); }
        }
    }

    private static final class ObservedToken {
        final String id;
        final int user;
        final long generation;
        final String packageName;
        final int type;
        final int flags;
        boolean cancellationConfirmed;

        ObservedToken(String id, JSONObject entry) throws Exception {
            this.id = id;
            user = entry.getInt("user");
            generation = entry.getLong("generation");
            packageName = entry.getString("package");
            type = entry.getInt("type");
            flags = entry.getInt("flags");
        }
    }

    private static final class BoundedWeakTokens<T> {
        private final WeakHashMap<IBinder, Entry<T>> values = new WeakHashMap<>();
        private final ArrayDeque<Entry<T>> order = new ArrayDeque<>();
        T get(IBinder binder) { Entry<T> entry = values.get(binder); return entry == null ? null : entry.value; }
        void remove(IBinder binder) { values.remove(binder); }
        void put(IBinder binder, T value) {
            Entry<T> entry = new Entry<>(binder, value); values.put(binder, entry); order.addLast(entry);
            while (order.size() > MAX_OBSERVED_TOKENS) {
                Entry<T> oldest = order.removeFirst(); IBinder key = oldest.binder.get();
                if (key != null && values.get(key) == oldest) values.remove(key);
            }
        }
        private static final class Entry<T> {
            final WeakReference<IBinder> binder;
            final T value;
            Entry(IBinder binder, T value) { this.binder = new WeakReference<>(binder); this.value = value; }
        }
    }

    private static void rememberToken(String id, JSONObject entry, PendingIntent pending, boolean retired) {
        if (pending == null) return;
        try {
            IBinder binder = PendingIntentCompat.getSender(pending).asBinder();
            ObservedToken observed = new ObservedToken(id, entry);
            if (retired) { activeTokens.remove(binder); retiredTokens.put(binder, observed); }
            else { retiredTokens.remove(binder); confirmedCancellations.remove(binder); activeTokens.put(binder, observed); }
            unregisteredTokens.remove(binder);
        } catch (Exception failure) {
            // History is diagnostic/isolation evidence, never a reason to cancel a real result.
            long now = SystemClock.elapsedRealtime();
            if (now >= nextHistoryWarning) {
                nextHistoryWarning = now + 5000;
                com.nexbox.core.utils.Slog.w("PendingIntent", "action=observeToken stage=failed reason="
                        + failure.getClass().getSimpleName());
            }
        }
    }

    private static void retireObserved(String id) {
        retireObserved(id, false);
    }

    private static void retireObserved(String id, boolean cancellationConfirmed) {
        java.util.Iterator<Map.Entry<IBinder, ObservedToken>> iterator = activeTokens.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<IBinder, ObservedToken> entry = iterator.next();
            if (entry.getValue().id.equals(id)) {
                entry.getValue().cancellationConfirmed |= cancellationConfirmed;
                IBinder binder = entry.getKey();
                if (binder != null) {
                    retiredTokens.put(binder, entry.getValue());
                    if (cancellationConfirmed) rememberCancellation(binder, entry.getValue());
                }
                iterator.remove();
            }
        }
    }

    private static void markCancelled(IBinder target) {
        ObservedToken observed = retiredTokens.get(target);
        if (observed != null) rememberCancellation(target, observed);
    }

    private static void rememberCancellation(IBinder target, ObservedToken observed) {
        observed.cancellationConfirmed = true;
        confirmedCancellations.put(target, observed);
        while (confirmedCancellations.size() > MAX_OBSERVED_TOKENS) {
            confirmedCancellations.remove(confirmedCancellations.keySet().iterator().next());
        }
    }

    private static Bundle retiredInfo(ObservedToken token, ProcessRecord caller) {
        if (token.user != caller.userId) return classification("cross_user_virtual");
        if (!PendingIntentRegistryPolicy.maySendCancelled(caller.getPackageName(), caller.userId,
                caller.userGeneration, token.packageName, token.user, token.generation,
                token.cancellationConfirmed)) return classification("stale_virtual");
        android.content.pm.ApplicationInfo application = BPackageManagerService.get()
                .getApplicationInfo(token.packageName, 0, caller.userId);
        if (application == null) return classification("stale_virtual");
        Bundle result = classification("cancelled_virtual");
        result.putString("package", token.packageName);
        result.putInt("uid", application.uid);
        result.putInt("type", token.type);
        result.putBoolean("immutable", (token.flags & PendingIntent.FLAG_IMMUTABLE) != 0);
        return result;
    }

    private static Bundle classification(String value) {
        Bundle result = new Bundle();
        result.putString("classification", value);
        return result;
    }

    private static ProcessRecord requireInfoCaller(ProcessRecord expected) throws Exception {
        ProcessRecord caller = XposedCallerGuard.requireGuest();
        com.nexbox.core.core.system.user.BUserInfo user = BUserManagerService.get().getUserInfo(caller.userId);
        if ((expected != null && caller != expected) || user == null || user.createTime != caller.userGeneration
                || caller.bActivityThread == null || !caller.bActivityThread.asBinder().isBinderAlive()) {
            throw new SecurityException("Expired PendingIntent caller");
        }
        return caller;
    }

    // Information queries must not trigger records()' cancellation/cleanup while holding a lock.
    private static JSONObject infoRecords() throws Exception {
        if (records != null) return records;
        if (informationRecords == null) informationRecords = readStoredRecords();
        return informationRecords;
    }

    private static JSONObject readStoredRecords() throws Exception {
        byte[] contents;
        try {
            contents = file.readFully();
        } catch (FileNotFoundException absent) {
            if (!PendingIntentStoreRecovery.isDefinitelyAbsent(file.getBaseFile(), backupFile(), pendingFile())) {
                throw absent;
            }
            return new JSONObject();
        }
        if (!PendingIntentStoreRecovery.isDefinitelyAbsent(backupFile(), pendingFile())) {
            throw new IOException("PendingIntent registry recovery remains unconfirmed");
        }
        return PendingIntentStoreRecovery.parseSingleObject(PendingIntentStoreRecovery.decodeUtf8(contents));
    }

    private static File backupFile() {
        return new File(file.getBaseFile().getPath() + ".bak");
    }

    private static File pendingFile() {
        return new File(file.getBaseFile().getPath() + ".new");
    }

    private static Bundle queryInfo(Bundle request) {
        try {
            IBinder target = request == null ? null : request.getBinder("target");
            // A concurrent registry write invalidates the complete observation. Retry only this
            // read-only lookup, never a token creation, cancellation or dispatch operation.
            for (int attempt = 0; attempt < 3; attempt++) {
                final ProcessRecord caller;
                final ArrayList<TokenSnapshot> snapshot = new ArrayList<>();
                final long version;
                final ObservedToken known;
                synchronized (lock()) {
                    caller = requireInfoCaller(null);
                    if (target == null) return classification("unregistered");
                    ObservedToken retired = confirmedCancellations.get(target);
                    if (retired == null) retired = retiredTokens.get(target);
                    if (retired != null) return retiredInfo(retired, caller);
                    known = activeTokens.get(target);
                    if (known != null) {
                        if (known.user != caller.userId) return classification("cross_user_virtual");
                        if (known.generation != caller.userGeneration) return classification("stale_virtual");
                        JSONObject entry = infoRecords().optJSONObject(known.id);
                        if (entry == null) {
                            activeTokens.remove(target); retiredTokens.put(target, known);
                            return classification("stale_virtual");
                        }
                        snapshot.add(new TokenSnapshot(known.id, entry));
                    } else {
                        Long absentAt = unregisteredTokens.get(target);
                        if (absentAt != null && absentAt == registryVersion) return classification("unregistered");
                        JSONObject current = infoRecords();
                        for (String id : keys(current)) snapshot.add(new TokenSnapshot(id, current.getJSONObject(id)));
                    }
                    version = registryVersion;
                }
                logLookup(known == null ? "scan" : "active", snapshot.size(), attempt);

                String match = null;
                PendingIntent matchedPending = null;
                TokenSnapshot matchedRecord = null;
                WeakHashMap<IBinder, ObservedToken> rebuilt = new WeakHashMap<>();
                // Cold/GC cache misses probe existing OS tokens outside all lifecycle locks.
                // Do not publish a partial rebuild if any platform or reflection lookup fails.
                for (TokenSnapshot entry : snapshot) {
                    PendingIntent pending = token(entry.id, entry.type, entry.flags, PendingIntent.FLAG_NO_CREATE);
                    if (pending == null) continue;
                    IBinder binder = PendingIntentCompat.getSender(pending).asBinder();
                    rebuilt.put(binder, entry.owner);
                    if (binder.equals(target)) {
                        match = entry.id;
                        matchedPending = pending;
                        matchedRecord = entry;
                    }
                }
                boolean hasUriGrantFlags = matchedRecord != null
                        && matchedRecord.hasActivityUriGrantFlags();

                synchronized (lock()) {
                    requireInfoCaller(caller);
                    if (version != registryVersion) continue;
                    activeTokens.putAll(rebuilt);
                    if (match == null) {
                        if (known != null) {
                            activeTokens.remove(target); retiredTokens.put(target, known);
                            // FLAG_NO_CREATE found no OS token for the previously observed exact
                            // capability. Let its current creator obtain the real START_CANCELED.
                            rememberCancellation(target, known);
                            return retiredInfo(known, caller);
                        }
                        unregisteredTokens.put(target, version);
                        return classification("unregistered");
                    }
                    JSONObject entry = infoRecords().optJSONObject(match);
                    if (entry == null) throw new IllegalStateException("PendingIntent index differs from its registry");
                    rememberToken(match, entry, matchedPending, false);
                    if (entry.getInt("user") != caller.userId) return classification("cross_user_virtual");
                    if (entry.getLong("generation") != caller.userGeneration) return classification("stale_virtual");
                    String runtimeId = entry.optString("runtimePayload", "");
                    if (!current(entry) || !runtimeId.isEmpty() && !runtimePayloads.containsKey(runtimeId)) return classification("stale_virtual");
                    android.content.pm.ApplicationInfo application = BPackageManagerService.get()
                            .getApplicationInfo(entry.getString("package"), 0, caller.userId);
                    if (application == null) return classification("stale_virtual");
                    Bundle result = classification("virtual");
                    result.putString("package", entry.getString("package"));
                    result.putInt("uid", application.uid);
                    result.putInt("type", entry.getInt("type"));
                    result.putBoolean("immutable", (entry.getInt("flags") & PendingIntent.FLAG_IMMUTABLE) != 0);
                    result.putBoolean("hasUriGrantFlags", hasUriGrantFlags);
                    return result;
                }
            }
            throw new IllegalStateException("PendingIntent registry changed during information lookup");
        } catch (SecurityException | IllegalArgumentException | IllegalStateException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IllegalStateException("PendingIntent information lookup failed", failure);
        }
    }

    private static final class TokenSnapshot {
        final String id;
        final int type;
        final int flags;
        final ObservedToken owner;
        final JSONObject record;
        final PendingIntentPayload runtimePayload;
        TokenSnapshot(String id, JSONObject entry) throws Exception {
            this.id = id; type = entry.getInt("type"); flags = entry.getInt("flags");
            owner = new ObservedToken(id, entry);
            record = entry;
            String runtimeId = entry.optString("runtimePayload", "");
            runtimePayload = runtimeId.isEmpty() ? null : runtimePayloads.get(runtimeId);
        }
        boolean hasActivityUriGrantFlags() {
            if (type != 2) return false;
            try {
                Bundle payload = runtimePayload == null
                        ? PendingIntentPayload.decode(record.getString("payload"))
                        : runtimePayload.copy();
                return GuestHostActivityUriGrantPolicy.hasUriGrantFlagsInPayload(
                        BundleCompat.getParcelableArray(payload, "intents"));
            } catch (Exception malformedPayload) {
                return true;
            }
        }
    }

    private static void logLookup(String stage, int probes, int attempt) {
        try {
            if (!com.nexbox.core.utils.Slog.isLoggable("PendingIntent", android.util.Log.DEBUG)) return;
            synchronized (VirtualPendingIntents.class) {
                long now = SystemClock.elapsedRealtime();
                if (now - lookupLogWindow >= 60_000) { lookupLogWindow = now; lookupLogCount = 0; }
                if (lookupLogCount++ >= 60) return;
            }
            com.nexbox.core.utils.Slog.d("PendingIntent", "action=infoLookup stage=" + stage
                    + " tokenProbes=" + probes + " attempt=" + attempt + " authority=metadata_only");
        } catch (Throwable ignored) { /* Observation cannot replace the metadata verdict. */ }
    }

    private static PendingIntent token(String id, JSONObject entry, int flags) throws Exception {
        return token(id, entry.getInt("type"), entry.getInt("flags"), flags);
    }

    private static PendingIntent token(String id, int type, int savedFlags, int flags) {
        Context context = NexBoxCore.getContext();
        Class<?> component = type == 2 ? PendingDispatchActivity.class : type == 1 ? PendingDispatchReceiver.class : PendingDispatchService.class;
        Intent carrier = new Intent(context, component);
        if (android.os.Build.VERSION.SDK_INT >= 29) carrier.setIdentifier("nexbox-pending:" + id);
        else carrier.setData(Uri.parse("nexbox-pending://dispatch/" + id));
        flags = (flags & (PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_UPDATE_CURRENT)) |
                (savedFlags & (PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_MUTABLE));
        if ((flags & (PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_MUTABLE)) == 0) flags |= PendingIntent.FLAG_MUTABLE;
        if (type == 2) return PendingIntent.getActivity(context, 0, carrier, flags);
        if (type == 1) return PendingIntent.getBroadcast(context, 0, carrier, flags);
        if (type == 5 && android.os.Build.VERSION.SDK_INT >= 26) return PendingIntent.getForegroundService(context, 0, carrier, flags);
        return PendingIntent.getService(context, 0, carrier, flags);
    }
    public static void dispatch(Intent carrier) {
        dispatch(carrier, null);
    }

    public static void dispatch(Intent carrier, BroadcastReceiver receiver) {
        try {
            final Intent[] intents;
            final int user;
            final int type;
            final long generation;
            final String creator;
            synchronized (lock()) {
                if (carrier == null) return;
                String identifier = android.os.Build.VERSION.SDK_INT >= 29 ? carrier.getIdentifier() : null;
                String id = identifier != null && identifier.startsWith("nexbox-pending:") ? identifier.substring(15) :
                        carrier.getData() != null && "nexbox-pending".equals(carrier.getScheme()) ? carrier.getData().getLastPathSegment() : null;
                if (id == null) return;
                JSONObject e = records().optJSONObject(id);
                if (e == null || !current(e)) return;
                String runtimeId = e.optString("runtimePayload", "");
                PendingIntentPayload runtime = runtimeId.isEmpty() ? null : runtimePayloads.get(runtimeId);
                if (!runtimeId.isEmpty() && runtime == null) throw new IllegalStateException("PendingIntent callback lifetime expired");
                Bundle payload = runtime == null ? PendingIntentPayload.decode(e.getString("payload")) : runtime.copy();
                Parcelable[] raw = BundleCompat.getParcelableArray(payload, "intents");
                intents = new Intent[raw.length];
                for (int i = 0; i < raw.length; i++) intents[i] = new Intent((Intent) raw[i]);
                Intent last = intents[intents.length - 1];
                String[] types = payload.getStringArray("types");
                if (types != null) for (int i = 0; i < intents.length && i < types.length; i++) intents[i].setDataAndType(intents[i].getData(), types[i]);
                intents[intents.length - 1] = PendingIntentDispatch.resultIntent(last, carrier, e.getInt("flags"));
                user = e.getInt("user");
                type = e.getInt("type");
                generation = e.getLong("generation");
                creator = e.getString("package");
                // Preserve one-shot consumption even if permission checks or connection fail.
                // No guest connection is made while the registry/lifecycle lock is held.
                if ((e.getInt("flags") & PendingIntent.FLAG_ONE_SHOT) != 0) {
                    retireObserved(id, true); // The OS consumed ONE_SHOT before invoking its carrier.
                    JSONObject next = copyObject(records());
                    next.remove(id);
                    save(next);
                }
            }
            Intent last = intents[intents.length - 1];
            if (type == 1) {
                BActivityManagerService.get().dispatchPendingBroadcast(last, user, generation, creator, receiver);
            } else if (type == 2) {
                if (GuestHostActivityUriGrantPolicy.hasUriGrantFlagsInPayload(intents)) {
                    ServiceContractDiagnostics.record("PendingIntent", "dispatch",
                            "rejected", "guest_activity_pending_intent_uri_grant_unavailable");
                    throw new SecurityException("Activity PendingIntent URI grants are unsupported");
                }
                for (Intent target : intents) {
                    target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    BActivityManagerService.get().startPendingIntentActivity(
                            target, user, generation, creator);
                }
            } else if (BActivityManagerService.get().startPendingService(last, last.getType(), type == 5,
                    user, generation, creator) == null) {
                throw new IllegalStateException("Pending service could not start");
            }
        } catch (Exception failure) {
            com.nexbox.core.utils.Slog.e("PendingIntent", "Dispatch failed", failure);
        }
    }
    public static void removeOwner(int user, String pkg) {
        synchronized (lock()) {
            try {
                confirmedCancellations.entrySet().removeIf(entry -> entry.getValue().user == user
                        && (pkg == null || pkg.equals(entry.getValue().packageName)));
                JSONObject before = records();
                JSONObject next = copyObject(before);
                ArrayList<TokenCancellation> cancellations = new ArrayList<>();
                for (String id : keys(before)) {
                    JSONObject e = before.getJSONObject(id);
                    if (e.getInt("user") != user || pkg != null && !pkg.equals(e.getString("package"))) continue;
                    PendingIntent pending = token(id, e, PendingIntent.FLAG_NO_CREATE);
                    cancellations.add(new TokenCancellation(id, e, pending));
                    next.remove(id);
                }
                if (cancellations.isEmpty()) {
                    BActivityManagerService.get().removeIntentSenderOwner(user, pkg);
                    return;
                }
                save(next);
                BActivityManagerService.get().removeIntentSenderOwner(user, pkg);
                int cancelFailures = 0;
                for (TokenCancellation cancellation : cancellations) {
                    rememberToken(cancellation.id, cancellation.entry, cancellation.pending, true);
                    retireObserved(cancellation.id);
                    if (cancellation.pending == null) continue;
                    try {
                        cancellation.pending.cancel();
                    } catch (RuntimeException failure) {
                        cancelFailures++;
                    }
                }
                if (cancelFailures > 0) {
                    com.nexbox.core.utils.Slog.w("PendingIntent", "action=removeOwner stage=tokenCancel"
                            + " user=" + user + " package=" + pkg
                            + " failed=" + cancelFailures + " routingRecordsRemoved=true");
                }
            } catch (Exception failure) { throw new IllegalStateException("Could not clean PendingIntents", failure); }
        }
    }
    private static final class TokenCancellation {
        final String id;
        final JSONObject entry;
        final PendingIntent pending;
        TokenCancellation(String id, JSONObject entry, PendingIntent pending) {
            this.id = id;
            this.entry = entry;
            this.pending = pending;
        }
    }
    private static ArrayList<String> keys(JSONObject object) {
        ArrayList<String> result = new ArrayList<>(); object.keys().forEachRemaining(result::add); return result;
    }
    private static JSONObject copyObject(JSONObject source) throws JSONException {
        JSONObject copy = new JSONObject();
        for (Iterator<String> keys = source.keys(); keys.hasNext(); ) {
            String key = keys.next();
            copy.put(key, source.get(key));
        }
        return copy;
    }
    private static void checkRuntimeCapacity(PendingIntentPayload payload, JSONObject previous) {
        if (payload.runtimeId == null) return;
        String replaced = previous == null ? "" : previous.optString("runtimePayload", "");
        int count = 1;
        long bytes = payload.byteCount;
        for (Map.Entry<String, PendingIntentPayload> entry : runtimePayloads.entrySet()) {
            if (entry.getKey().equals(replaced)) continue;
            count++;
            bytes += entry.getValue().byteCount;
        }
        if (count > MAX_RUNTIME_PAYLOADS || bytes > MAX_RUNTIME_BYTES) {
            throw new IllegalStateException("Too many live PendingIntent callbacks");
        }
    }
}
