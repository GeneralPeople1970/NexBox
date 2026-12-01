package com.nexbox.core.core.system.os;

import java.nio.file.Path;
import java.nio.file.Paths;

final class StorageMkdirsPolicy {
    private StorageMkdirsPolicy() { }

    static boolean hasParentComponent(String path) {
        if (path == null || path.isEmpty()) return true;
        for (String component : path.replace('\\', '/').split("/")) {
            if ("..".equals(component)) return true;
        }
        return false;
    }

    static boolean isAllowedCanonicalDirectory(String externalUserRoot, String targetPath,
            String packageName) {
        if (!validPackagePathComponent(packageName)
                || !isNormalizedAbsolutePath(externalUserRoot)
                || !isNormalizedAbsolutePath(targetPath)) {
            return false;
        }
        Path root = Paths.get(externalUserRoot);
        Path target = Paths.get(targetPath);
        for (String category : new String[]{"data", "obb", "media"}) {
            Path packageRoot = root.resolve("Android").resolve(category).resolve(packageName);
            if (target.equals(packageRoot) || target.startsWith(packageRoot)) return true;
        }
        return false;
    }

    private static boolean validPackagePathComponent(String packageName) {
        return packageName != null && !packageName.isEmpty()
                && !".".equals(packageName) && !"..".equals(packageName)
                && packageName.indexOf('/') < 0 && packageName.indexOf('\\') < 0;
    }

    private static boolean isNormalizedAbsolutePath(String path) {
        if (path == null || path.isEmpty()) return false;
        try {
            Path candidate = Paths.get(path);
            return candidate.isAbsolute() && candidate.normalize().equals(candidate);
        } catch (RuntimeException invalidPath) {
            return false;
        }
    }
}
