



#include "IO.h"
#include "Log.h"
#include <cstdlib>
#include <cstring>

jmethodID getAbsolutePathMethodId;

list<IO::RelocateInfo> relocate_rule;

static bool insidePath(const char *path, const char *root) {
    if (path == nullptr || root == nullptr || root[0] == '\0') return false;
    const size_t length = strlen(root);
    return strncmp(path, root, length) == 0
            && (root[length - 1] == '/' || path[length] == '\0' || path[length] == '/');
}

static char *replacePrefix(const char *path, const char *source, const char *destination) {
    const char *suffix = path + strlen(source);
    const size_t destinationLength = strlen(destination);
    const size_t suffixLength = strlen(suffix);
    char *result = static_cast<char *>(malloc(destinationLength + suffixLength + 1));
    if (result == nullptr) return nullptr;
    memcpy(result, destination, destinationLength);
    memcpy(result + destinationLength, suffix, suffixLength + 1);
    return result;
}

const char *IO::redirectPath(const char *__path) {
    if (__path == nullptr) return nullptr;
    
    if (strstr(__path, "resource-cache")) {
        ALOGD("Blocking resource-cache path: %s", __path);
        return "/dev/null";
    }
    
    
    if (strstr(__path, "@idmap")) {
        ALOGD("Blocking idmap path: %s", __path);
        return "/dev/null";
    }
    
    
    if (strstr(__path, "systemui") && (strstr(__path, ".frro") || strstr(__path, "-accent-") || strstr(__path, "-dynamic-") || strstr(__path, "-neutral-"))) {
        ALOGD("Blocking systemui problematic path: %s", __path);
        return "/dev/null";
    }
    
    
    if (strstr(__path, "data@resource-cache@")) {
        ALOGD("Blocking data@resource-cache@ pattern: %s", __path);
        return "/dev/null";
    }
    
    
    if (strstr(__path, ".frro")) {
        ALOGD("Blocking .frro file: %s", __path);
        return "/dev/null";
    }
    
    
    if (strstr(__path, "systemui")) {
        ALOGD("Blocking systemui path: %s", __path);
        return "/dev/null";
    }

    // Recognize already-relocated destinations structurally, not by a product-name
    // substring. Historical root aliases can then reach the new root exactly once.
    for (const IO::RelocateInfo &info : relocate_rule) {
        if (insidePath(__path, info.relocatePath)) return __path;
    }
    list<IO::RelocateInfo>::iterator iterator;
    for (iterator = relocate_rule.begin(); iterator != relocate_rule.end(); ++iterator) {
        IO::RelocateInfo info = *iterator;
        if (insidePath(__path, info.targetPath)) {
            char *ret = replacePrefix(__path, info.targetPath, info.relocatePath);
            return ret == nullptr ? __path : ret;
        }
    }
    return __path;
}

jstring IO::redirectPath(JNIEnv *env, jstring path) {




    return BoxCore::redirectPathString(env, path);
}

jobject IO::redirectPath(JNIEnv *env, jobject path) {






    return BoxCore::redirectPathFile(env, path);
}

void IO::addRule(const char *targetPath, const char *relocatePath) {
    IO::RelocateInfo info{};
    info.targetPath = targetPath;
    info.relocatePath = relocatePath;
    relocate_rule.push_back(info);
}

void IO::init(JNIEnv *env) {
    jclass tmpFile = env->FindClass("java/io/File");
    getAbsolutePathMethodId = env->GetMethodID(tmpFile, "getAbsolutePath", "()Ljava/lang/String;");
}
