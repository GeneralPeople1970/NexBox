package top.niunaijun.blackbox.core.system.xposed;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Immutable, Android-independent configuration; deliberately contains no executable paths. */
public final class XposedConfigState {
    private static final int MAGIC = 0x4e585053;
    private static final int VERSION = 1;
    public static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_ITEMS = 10000;

    public static final class ModuleConfig {
        public final boolean enabled;
        public final Set<String> scope;

        public ModuleConfig(boolean enabled, Collection<String> scope) {
            TreeSet<String> targets = new TreeSet<>();
            if (scope != null) {
                for (String target : scope) {
                    requirePackage(target);
                    targets.add(target);
                }
            }
            if (targets.size() > MAX_ITEMS) throw new IllegalArgumentException("Too many targets");
            this.scope = Collections.unmodifiableSet(targets);
            this.enabled = enabled && !targets.isEmpty();
        }
    }

    public final long revision;
    public final boolean legacyMigrated;
    public final Set<String> pendingLegacy;
    private final Map<Integer, Map<String, ModuleConfig>> users;

    private XposedConfigState(long revision, boolean migrated, Collection<String> pending,
                              Map<Integer, Map<String, ModuleConfig>> users) {
        this.revision = revision;
        legacyMigrated = migrated;
        pendingLegacy = Collections.unmodifiableSet(new TreeSet<>(pending));
        TreeMap<Integer, Map<String, ModuleConfig>> copy = new TreeMap<>();
        for (Map.Entry<Integer, Map<String, ModuleConfig>> entry : users.entrySet()) {
            copy.put(entry.getKey(), Collections.unmodifiableMap(new TreeMap<>(entry.getValue())));
        }
        this.users = Collections.unmodifiableMap(copy);
    }

    public static XposedConfigState empty() {
        return new XposedConfigState(0, false, Collections.emptySet(), Collections.emptyMap());
    }

    public Map<String, ModuleConfig> modules(int userId) {
        requireUser(userId);
        Map<String, ModuleConfig> result = users.get(userId);
        return result == null ? Collections.emptyMap() : result;
    }

    public XposedConfigState withModule(int userId, String module, boolean enabled, Collection<String> scope) {
        requireUser(userId);
        requirePackage(module);
        Map<Integer, Map<String, ModuleConfig>> next = mutableUsers();
        Map<String, ModuleConfig> entries = next.computeIfAbsent(userId, ignored -> new TreeMap<>());
        entries.put(module, new ModuleConfig(enabled, scope));
        TreeSet<String> pending = new TreeSet<>(pendingLegacy);
        pending.remove(module);
        return new XposedConfigState(revision + 1, legacyMigrated, pending, next);
    }

    public XposedConfigState migrateLegacy(Collection<String> packages) {
        if (legacyMigrated) return this;
        TreeSet<String> pending = new TreeSet<>();
        for (String name : packages) if (isPackage(name)) pending.add(name);
        // Old global switches are candidates only. They do not grant any per-user scope.
        return new XposedConfigState(revision + 1, true, pending, users);
    }

    public XposedConfigState removePackage(int userId, String packageName, boolean allUsers) {
        requirePackage(packageName);
        if (!allUsers) requireUser(userId);
        Map<Integer, Map<String, ModuleConfig>> next = mutableUsers();
        for (Map.Entry<Integer, Map<String, ModuleConfig>> entry : next.entrySet()) {
            if (!allUsers && entry.getKey() != userId) continue;
            Map<String, ModuleConfig> modules = entry.getValue();
            modules.remove(packageName);
            for (Map.Entry<String, ModuleConfig> module : modules.entrySet()) {
                if (module.getValue().scope.contains(packageName)) {
                    TreeSet<String> scope = new TreeSet<>(module.getValue().scope);
                    scope.remove(packageName);
                    module.setValue(new ModuleConfig(module.getValue().enabled, scope));
                }
            }
        }
        TreeSet<String> pending = new TreeSet<>(pendingLegacy);
        if (allUsers) pending.remove(packageName);
        return new XposedConfigState(revision + 1, legacyMigrated, pending, next);
    }

    public XposedConfigState removeUser(int userId) {
        requireUser(userId);
        Map<Integer, Map<String, ModuleConfig>> next = mutableUsers();
        next.remove(userId);
        return new XposedConfigState(revision + 1, legacyMigrated, pendingLegacy, next);
    }

    private Map<Integer, Map<String, ModuleConfig>> mutableUsers() {
        Map<Integer, Map<String, ModuleConfig>> result = new TreeMap<>();
        for (Map.Entry<Integer, Map<String, ModuleConfig>> entry : users.entrySet()) {
            result.put(entry.getKey(), new TreeMap<>(entry.getValue()));
        }
        return result;
    }

    public byte[] encode() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(MAGIC);
        out.writeInt(VERSION);
        out.writeLong(revision);
        out.writeBoolean(legacyMigrated);
        writeNames(out, pendingLegacy);
        out.writeInt(users.size());
        for (Map.Entry<Integer, Map<String, ModuleConfig>> user : users.entrySet()) {
            out.writeInt(user.getKey());
            out.writeInt(user.getValue().size());
            for (Map.Entry<String, ModuleConfig> module : user.getValue().entrySet()) {
                out.writeUTF(module.getKey());
                out.writeBoolean(module.getValue().enabled);
                writeNames(out, module.getValue().scope);
            }
        }
        out.flush();
        if (bytes.size() > MAX_BYTES) throw new IOException("Xposed config is too large");
        return bytes.toByteArray();
    }

    public static XposedConfigState decode(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length > MAX_BYTES) throw new IOException("Invalid config size");
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
            if (in.readInt() != MAGIC || in.readInt() != VERSION) throw new IOException("Unknown config format");
            long revision = in.readLong();
            if (revision < 0) throw new IOException("Invalid revision");
            boolean migrated = in.readBoolean();
            Set<String> pending = readNames(in);
            Map<Integer, Map<String, ModuleConfig>> users = new TreeMap<>();
            int userCount = count(in);
            for (int i = 0; i < userCount; i++) {
                int userId = in.readInt();
                requireUser(userId);
                Map<String, ModuleConfig> modules = new TreeMap<>();
                int moduleCount = count(in);
                for (int j = 0; j < moduleCount; j++) {
                    String name = in.readUTF();
                    requirePackage(name);
                    boolean enabled = in.readBoolean();
                    if (modules.put(name, new ModuleConfig(enabled, readNames(in))) != null) {
                        throw new IOException("Duplicate module");
                    }
                }
                if (users.put(userId, modules) != null) throw new IOException("Duplicate user");
            }
            if (in.available() != 0) throw new IOException("Unexpected trailing config bytes");
            return new XposedConfigState(revision, migrated, pending, users);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid Xposed config", e);
        }
    }

    private static void writeNames(DataOutputStream out, Collection<String> names) throws IOException {
        out.writeInt(names.size());
        for (String name : names) out.writeUTF(name);
    }

    private static Set<String> readNames(DataInputStream in) throws IOException {
        int count = count(in);
        TreeSet<String> names = new TreeSet<>();
        for (int i = 0; i < count; i++) {
            String name = in.readUTF();
            requirePackage(name);
            if (!names.add(name)) throw new IOException("Duplicate package");
        }
        return names;
    }

    private static int count(DataInputStream in) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > MAX_ITEMS) throw new IOException("Invalid item count");
        return count;
    }

    public static Set<String> parseLegacy(String text) {
        TreeSet<String> result = new TreeSet<>();
        if (text == null) return result;
        for (String line : text.split("\\r?\\n")) {
            String name = line.trim();
            if (isPackage(name)) result.add(name);
        }
        return result;
    }

    public static boolean isPackage(String name) {
        return name != null && name.length() <= 255
                && name.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+");
    }

    public static void requirePackage(String name) {
        if (!isPackage(name)) throw new IllegalArgumentException("Invalid package name");
    }

    public static void requireUser(int userId) {
        if (userId < 0) throw new IllegalArgumentException("A concrete virtual user is required");
    }
}
