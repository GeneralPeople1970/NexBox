



#include "IO.h"
#include "Log.h"
#include <cstring>
#include <mutex>
#include <vector>

jmethodID getAbsolutePathMethodId;

static std::vector<IO::RelocateInfo> relocate_rule;
static std::mutex rule_mutex;

static bool insidePath(const char *path, const char *root) {
    if (path == nullptr || root == nullptr || root[0] == '\0') return false;
    const size_t length = strlen(root);
    return strncmp(path, root, length) == 0
            && (root[length - 1] == '/' || path[length] == '\0' || path[length] == '/');
}

std::string IO::redirectPath(const char *__path) {
    if (__path == nullptr) return {};
    if (__path[0] != '/') return __path;

    // Recognize already-relocated destinations structurally, not by a product-name
    // substring. Historical root aliases can then reach the new root exactly once.
    std::lock_guard<std::mutex> lock(rule_mutex);
    for (const IO::RelocateInfo &info : relocate_rule) {
        if (insidePath(__path, info.relocatePath.c_str())) return __path;
    }
    const IO::RelocateInfo *match = nullptr;
    for (const IO::RelocateInfo &info : relocate_rule) {
        if (insidePath(__path, info.targetPath.c_str())
                && (match == nullptr || info.targetPath.size() > match->targetPath.size())) match = &info;
    }
    if (match != nullptr) return match->relocatePath + (__path + match->targetPath.size());
    return __path;
}

jstring IO::redirectPath(JNIEnv *env, jstring path) {
    return BoxCore::redirectPathString(env, path);
}

jobject IO::redirectPath(JNIEnv *env, jobject path) {
    return BoxCore::redirectPathFile(env, path);
}

void IO::addRule(const char *targetPath, const char *relocatePath) {
    if (targetPath == nullptr || relocatePath == nullptr) return;
    std::lock_guard<std::mutex> lock(rule_mutex);
    for (const auto &info : relocate_rule) {
        if (info.targetPath == targetPath) return;
    }
    relocate_rule.push_back({targetPath, relocatePath});
}

void IO::init(JNIEnv *env) {
    jclass tmpFile = env->FindClass("java/io/File");
    if (tmpFile == nullptr) return;
    getAbsolutePathMethodId = env->GetMethodID(tmpFile, "getAbsolutePath", "()Ljava/lang/String;");
    env->DeleteLocalRef(tmpFile);
}
