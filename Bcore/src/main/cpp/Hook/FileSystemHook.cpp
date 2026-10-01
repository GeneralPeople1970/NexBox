#include "FileSystemHook.h"
#include "IO.h"
#include "Log.h"
#include "xdl.h"
#include "Dobby/dobby.h"
#include <array>
#include <cerrno>
#include <cstdarg>
#include <cstdio>
#include <dirent.h>
#include <fcntl.h>
#include <mutex>
#include <new>
#include <sys/stat.h>
#include <unistd.h>

namespace {
thread_local bool inFileHook = false;
std::once_flag installed;

class FileCall {
public:
    FileCall() : previous(inFileHook) { inFileHook = true; }
    ~FileCall() { inFileHook = previous; }
private:
    bool previous;
};

// Relative *at paths retain their dirfd semantics. A directory opened through a
// redirected absolute path already addresses the private backing directory.
template<typename Result, typename Call>
Result route(const char *path, Result failure, Call call) {
    if (inFileHook || path == nullptr || path[0] != '/') return call(path);
    FileCall scope;
    const int savedErrno = errno;
    try {
        std::string redirected = IO::redirectPath(path);
        errno = savedErrno;
        return call(redirected.c_str());
    } catch (const std::bad_alloc &) {
        errno = ENOMEM;
    } catch (...) {
        errno = EIO;
    }
    return failure;
}

bool needsMode(int flags) {
    return (flags & O_CREAT) != 0 || (flags & O_TMPFILE) == O_TMPFILE;
}

int (*original_open)(const char *, int, ...) = nullptr;
int mapped_open(const char *path, int flags, ...) {
    mode_t mode = 0;
    if (needsMode(flags)) {
        va_list args;
        va_start(args, flags);
        mode = va_arg(args, mode_t);
        va_end(args);
    }
    return route(path, -1, [&](const char *mapped) { return original_open(mapped, flags, mode); });
}

int (*original_open64)(const char *, int, ...) = nullptr;
int mapped_open64(const char *path, int flags, ...) {
    mode_t mode = 0;
    if (needsMode(flags)) {
        va_list args;
        va_start(args, flags);
        mode = va_arg(args, mode_t);
        va_end(args);
    }
    return route(path, -1, [&](const char *mapped) { return original_open64(mapped, flags, mode); });
}

int (*original_openat)(int, const char *, int, ...) = nullptr;
int mapped_openat(int dirfd, const char *path, int flags, ...) {
    mode_t mode = 0;
    if (needsMode(flags)) {
        va_list args;
        va_start(args, flags);
        mode = va_arg(args, mode_t);
        va_end(args);
    }
    return route(path, -1, [&](const char *mapped) { return original_openat(dirfd, mapped, flags, mode); });
}

int (*original_openat64)(int, const char *, int, ...) = nullptr;
int mapped_openat64(int dirfd, const char *path, int flags, ...) {
    mode_t mode = 0;
    if (needsMode(flags)) {
        va_list args;
        va_start(args, flags);
        mode = va_arg(args, mode_t);
        va_end(args);
    }
    return route(path, -1, [&](const char *mapped) { return original_openat64(dirfd, mapped, flags, mode); });
}

int (*original___open_2)(const char *, int) = nullptr;
int mapped___open_2(const char *path, int flags) {
    return route(path, -1, [&](const char *mapped) { return original___open_2(mapped, flags); });
}

int (*original___openat_2)(int, const char *, int) = nullptr;
int mapped___openat_2(int dirfd, const char *path, int flags) {
    return route(path, -1, [&](const char *mapped) { return original___openat_2(dirfd, mapped, flags); });
}

int (*original_stat)(const char *, struct stat *) = nullptr;
int mapped_stat(const char *path, struct stat *status) {
    return route(path, -1, [&](const char *mapped) { return original_stat(mapped, status); });
}

int (*original_lstat)(const char *, struct stat *) = nullptr;
int mapped_lstat(const char *path, struct stat *status) {
    return route(path, -1, [&](const char *mapped) { return original_lstat(mapped, status); });
}

int (*original_fstatat)(int, const char *, struct stat *, int) = nullptr;
int mapped_fstatat(int dirfd, const char *path, struct stat *status, int flags) {
    return route(path, -1, [&](const char *mapped) { return original_fstatat(dirfd, mapped, status, flags); });
}

int (*original_stat64)(const char *, struct stat64 *) = nullptr;
int mapped_stat64(const char *path, struct stat64 *status) {
    return route(path, -1, [&](const char *mapped) { return original_stat64(mapped, status); });
}

int (*original_lstat64)(const char *, struct stat64 *) = nullptr;
int mapped_lstat64(const char *path, struct stat64 *status) {
    return route(path, -1, [&](const char *mapped) { return original_lstat64(mapped, status); });
}

int (*original_fstatat64)(int, const char *, struct stat64 *, int) = nullptr;
int mapped_fstatat64(int dirfd, const char *path, struct stat64 *status, int flags) {
    return route(path, -1, [&](const char *mapped) { return original_fstatat64(dirfd, mapped, status, flags); });
}

int (*original_access)(const char *, int) = nullptr;
int mapped_access(const char *path, int mode) {
    return route(path, -1, [&](const char *mapped) { return original_access(mapped, mode); });
}

int (*original_faccessat)(int, const char *, int, int) = nullptr;
int mapped_faccessat(int dirfd, const char *path, int mode, int flags) {
    return route(path, -1, [&](const char *mapped) { return original_faccessat(dirfd, mapped, mode, flags); });
}

DIR * (*original_opendir)(const char *) = nullptr;
DIR * mapped_opendir(const char *path) {
    return route(path, static_cast<DIR *>(nullptr), [&](const char *mapped) { return original_opendir(mapped); });
}

ssize_t (*original_readlink)(const char *, char *, size_t) = nullptr;
ssize_t mapped_readlink(const char *path, char *buffer, size_t size) {
    return route(path, static_cast<ssize_t>(-1), [&](const char *mapped) { return original_readlink(mapped, buffer, size); });
}

ssize_t (*original_readlinkat)(int, const char *, char *, size_t) = nullptr;
ssize_t mapped_readlinkat(int dirfd, const char *path, char *buffer, size_t size) {
    return route(path, static_cast<ssize_t>(-1), [&](const char *mapped) { return original_readlinkat(dirfd, mapped, buffer, size); });
}

FILE * (*original_fopen)(const char *, const char *) = nullptr;
FILE * mapped_fopen(const char *path, const char *mode) {
    return route(path, static_cast<FILE *>(nullptr), [&](const char *mapped) { return original_fopen(mapped, mode); });
}

FILE * (*original_fopen64)(const char *, const char *) = nullptr;
FILE * mapped_fopen64(const char *path, const char *mode) {
    return route(path, static_cast<FILE *>(nullptr), [&](const char *mapped) { return original_fopen64(mapped, mode); });
}

struct InstalledHook { void *address; void *trampoline; int signature; };
std::array<InstalledHook, 20> hooks{};
size_t hookCount = 0;
int missingCount = 0, failedCount = 0;

void install(void *library, const char *name, void *replacement, void **original, int signature) {
    void *address = xdl_sym(library, name, nullptr);
    if (address == nullptr) { ++missingCount; return; }
    for (size_t index = 0; index < hookCount; index++) {
        if (hooks[index].address == address) {
            // Bionic exports 32/64 aliases at the same address. Never hook our own detour.
            if (hooks[index].signature != signature) { ++failedCount; return; }
            *original = hooks[index].trampoline;
            return;
        }
    }
    *original = address;
    if (DobbyHook(address, replacement, original) != 0 || *original == nullptr) {
        ++failedCount;
        return;
    }
    hooks[hookCount++] = {address, *original, signature};
}
}

void FileSystemHook::init() {
    std::call_once(installed, [] {
        FileCall scope;
        void *library = xdl_open("libc.so", XDL_DEFAULT);
        if (library == nullptr) { ALOGE("FileSystemHook: libc unavailable"); return; }
        install(library, "open", reinterpret_cast<void *>(mapped_open),
                reinterpret_cast<void **>(&original_open), 1);
        install(library, "open64", reinterpret_cast<void *>(mapped_open64),
                reinterpret_cast<void **>(&original_open64), 1);
        install(library, "openat", reinterpret_cast<void *>(mapped_openat),
                reinterpret_cast<void **>(&original_openat), 2);
        install(library, "openat64", reinterpret_cast<void *>(mapped_openat64),
                reinterpret_cast<void **>(&original_openat64), 2);
        install(library, "__open_2", reinterpret_cast<void *>(mapped___open_2),
                reinterpret_cast<void **>(&original___open_2), 3);
        install(library, "__openat_2", reinterpret_cast<void *>(mapped___openat_2),
                reinterpret_cast<void **>(&original___openat_2), 4);
        install(library, "stat", reinterpret_cast<void *>(mapped_stat),
                reinterpret_cast<void **>(&original_stat), 5);
        install(library, "lstat", reinterpret_cast<void *>(mapped_lstat),
                reinterpret_cast<void **>(&original_lstat), 5);
        install(library, "fstatat", reinterpret_cast<void *>(mapped_fstatat),
                reinterpret_cast<void **>(&original_fstatat), 6);
        install(library, "stat64", reinterpret_cast<void *>(mapped_stat64),
                reinterpret_cast<void **>(&original_stat64), sizeof(struct stat) == sizeof(struct stat64) ? 5 : 13);
        install(library, "lstat64", reinterpret_cast<void *>(mapped_lstat64),
                reinterpret_cast<void **>(&original_lstat64), sizeof(struct stat) == sizeof(struct stat64) ? 5 : 13);
        install(library, "fstatat64", reinterpret_cast<void *>(mapped_fstatat64),
                reinterpret_cast<void **>(&original_fstatat64), sizeof(struct stat) == sizeof(struct stat64) ? 6 : 14);
        install(library, "access", reinterpret_cast<void *>(mapped_access),
                reinterpret_cast<void **>(&original_access), 7);
        install(library, "faccessat", reinterpret_cast<void *>(mapped_faccessat),
                reinterpret_cast<void **>(&original_faccessat), 8);
        install(library, "opendir", reinterpret_cast<void *>(mapped_opendir),
                reinterpret_cast<void **>(&original_opendir), 9);
        install(library, "readlink", reinterpret_cast<void *>(mapped_readlink),
                reinterpret_cast<void **>(&original_readlink), 10);
        install(library, "readlinkat", reinterpret_cast<void *>(mapped_readlinkat),
                reinterpret_cast<void **>(&original_readlinkat), 11);
        install(library, "fopen", reinterpret_cast<void *>(mapped_fopen),
                reinterpret_cast<void **>(&original_fopen), 12);
        install(library, "fopen64", reinterpret_cast<void *>(mapped_fopen64),
                reinterpret_cast<void **>(&original_fopen64), 12);
        xdl_close(library);
        ALOGD("FileSystemHook: installed=%zu missing=%d failed=%d", hookCount, missingCount, failedCount);
    });
}
