



#include "BinderHook.h"
#include <android/binder_ibinder.h>
#include <atomic>
#include <cstdint>
#include <unistd.h>
#include "JniHook/JniHook.h"

namespace {
constexpr int kFirstApplicationUid = 10000;
constexpr uint64_t pack(int first, int second) {
    return (static_cast<uint64_t>(static_cast<uint32_t>(first)) << 32)
            | static_cast<uint32_t>(second);
}
int first(uint64_t value) { return static_cast<int32_t>(value >> 32); }
int second(uint64_t value) { return static_cast<int32_t>(value); }

std::atomic<uint64_t> processIdentity{pack(-1, -1)};
static_assert(std::atomic<uint64_t>::is_always_lock_free);
thread_local uint64_t incomingIdentity = pack(-1, -1);
thread_local int asyncUid = -1;
thread_local bool systemProvider = false;

// CriticalNative has no JNI transition frame. Even an attached JNIEnv cannot be used
// to reenter Java here: a GC/stack checkpoint would walk the caller with the wrong PC.
int mapCallingUid(int realUid) {
    const auto identity = processIdentity.load(std::memory_order_acquire);
    if (realUid != first(identity) || second(identity) < kFirstApplicationUid) return realUid;
    const pid_t callerPid = AIBinder_getCallingPid();
    if (callerPid == 0) return asyncUid >= kFirstApplicationUid ? asyncUid : realUid;
    if (callerPid == getpid()) return systemProvider ? realUid : second(identity);
    return callerPid == first(incomingIdentity) && second(incomingIdentity) >= kFirstApplicationUid
            ? second(incomingIdentity) : realUid;
}
}

HOOK_JNI(jint, getCallingUid, JNIEnv *env, jclass obj) {
    return mapCallingUid(orig_getCallingUid(env, obj));
}

static jint (*orig_getCallingUidCritical)() = nullptr;

static jint getCallingUidCritical() {
    return mapCallingUid(orig_getCallingUidCritical());
}

void BinderHook::configureIdentity(JNIEnv *env, jclass, jint hostUid, jint guestUid) {
    const uint64_t requested = pack(hostUid, guestUid);
    uint64_t expected = pack(-1, -1);
    if (hostUid < kFirstApplicationUid || guestUid < kFirstApplicationUid
            || (!processIdentity.compare_exchange_strong(expected, requested,
                    std::memory_order_release, std::memory_order_relaxed) && expected != requested)) {
        jclass failure = env->FindClass("java/lang/IllegalStateException");
        if (failure != nullptr) env->ThrowNew(failure, "Cannot replace the bound Binder identity");
    }
}

jlong BinderHook::realCallingIdentity(JNIEnv *, jclass) {
    return static_cast<jlong>(pack(AIBinder_getCallingUid(), AIBinder_getCallingPid()));
}

jlong BinderHook::replaceIncomingIdentity(JNIEnv *, jclass, jlong identity) {
    const auto previous = incomingIdentity;
    incomingIdentity = static_cast<uint64_t>(identity);
    return static_cast<jlong>(previous);
}

void BinderHook::setAsyncUid(JNIEnv *, jclass, jint uid) { asyncUid = uid; }
void BinderHook::setSystemProvider(JNIEnv *, jclass, jboolean system) { systemProvider = system; }


void BinderHook::init(JNIEnv *env) {
    const char *clazz = "android/os/Binder";
    JniHook::HookJniFun(env, clazz, "getCallingUid", "()I", (void *) new_getCallingUid,
                        (void **) (&orig_getCallingUid), true,
                        reinterpret_cast<void *>(getCallingUidCritical),
                        reinterpret_cast<void **>(&orig_getCallingUidCritical));
}
