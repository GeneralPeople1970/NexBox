#include <jni.h>
#include <dobby.h>
#include <lsplant.hpp>
#include <mutex>
#include <string>
#include <vector>
#include "xdl.h"

namespace {
bool initialized = false;
void* art_handle = nullptr; // Resolvers retained by LSPlant must outlive JNI_OnLoad.
std::mutex symbol_mutex;

void report_initialization_failure(JNIEnv* env, jclass bridge, const char* detail, jthrowable failure = nullptr) {
    auto report = env->GetStaticMethodID(bridge, "reportInitializationFailure", "(Ljava/lang/String;Ljava/lang/Throwable;)V");
    if (report == nullptr) { env->ExceptionClear(); return; }
    auto message = env->NewStringUTF(detail);
    if (message != nullptr) {
        env->CallStaticVoidMethod(bridge, report, message, failure);
        env->DeleteLocalRef(message);
    }
    // Reporting is best-effort and must not replace the original initialization result.
    if (env->ExceptionCheck()) env->ExceptionClear();
}

void* resolve(const std::string_view name, bool prefix) {
    std::lock_guard lock(symbol_mutex);
    const std::string symbol(name); // string_view need not be nul-terminated.
    if (prefix) return nexbox_xdl_sym_prefix(art_handle, symbol.c_str());
    if (auto* value = xdl_sym(art_handle, symbol.c_str(), nullptr)) return value;
    return xdl_dsym(art_handle, symbol.c_str(), nullptr);
}

jboolean ready(JNIEnv*, jclass) { return initialized; }
jobject hook(JNIEnv* env, jclass, jobject target, jobject dispatcher, jobject callback) {
    if (!initialized || !target || !dispatcher || !callback) return nullptr;
    return lsplant::Hook(env, target, dispatcher, callback);
}
jboolean deoptimize(JNIEnv* env, jclass, jobject target) {
    return initialized && target && lsplant::Deoptimize(env, target);
}

jobject allocate_instance(JNIEnv* env, jclass, jclass type) {
    return env->AllocObject(type);
}

jobject class_initializer(JNIEnv* env, jclass, jclass type) {
    return initialized ? lsplant::GetClassInitializer(env, type) : nullptr;
}

char primitive_type(JNIEnv* env, jobject type) {
    auto cls = env->FindClass("java/lang/Class");
    auto is_primitive = env->GetMethodID(cls, "isPrimitive", "()Z");
    if (!env->CallBooleanMethod(type, is_primitive)) { env->DeleteLocalRef(cls); return 'L'; }
    auto get_name = env->GetMethodID(cls, "getName", "()Ljava/lang/String;");
    auto name = static_cast<jstring>(env->CallObjectMethod(type, get_name));
    const char* chars = env->GetStringUTFChars(name, nullptr);
    std::string value(chars);
    env->ReleaseStringUTFChars(name, chars);
    env->DeleteLocalRef(name);
    env->DeleteLocalRef(cls);
    if (value == "boolean") return 'Z';
    if (value == "byte") return 'B';
    if (value == "char") return 'C';
    if (value == "short") return 'S';
    if (value == "int") return 'I';
    if (value == "long") return 'J';
    if (value == "float") return 'F';
    if (value == "double") return 'D';
    return 'V';
}

// Only called after Java validates receiver, arity and reflection-compatible primitive widening.
jobject invoke_special(JNIEnv* env, jclass, jobject method, jclass owner, jobject receiver,
                       jobjectArray args, jobjectArray types, jobject return_type) {
    const auto count = env->GetArrayLength(args);
    if (env->PushLocalFrame(count * 3 + 32) < 0) return nullptr;
    auto number = env->FindClass("java/lang/Number");
    auto character = env->FindClass("java/lang/Character");
    auto boolean = env->FindClass("java/lang/Boolean");
    auto char_value = env->GetMethodID(character, "charValue", "()C");
    std::vector<jvalue> values(count);
    for (jsize i = 0; i < count; ++i) {
        jobject value = env->GetObjectArrayElement(args, i);
        jobject type = env->GetObjectArrayElement(types, i);
        const char kind = primitive_type(env, type);
        const bool is_char = value && env->IsInstanceOf(value, character);
        const jchar c = is_char ? env->CallCharMethod(value, char_value) : 0;
        switch (kind) {
            case 'L': values[i].l = value; break;
            case 'Z': values[i].z = env->CallBooleanMethod(value, env->GetMethodID(boolean, "booleanValue", "()Z")); break;
            case 'C': values[i].c = c; break;
            case 'B': values[i].b = env->CallByteMethod(value, env->GetMethodID(number, "byteValue", "()B")); break;
            case 'S': values[i].s = env->CallShortMethod(value, env->GetMethodID(number, "shortValue", "()S")); break;
            case 'I': values[i].i = is_char ? c : env->CallIntMethod(value, env->GetMethodID(number, "intValue", "()I")); break;
            case 'J': values[i].j = is_char ? c : env->CallLongMethod(value, env->GetMethodID(number, "longValue", "()J")); break;
            case 'F': values[i].f = is_char ? c : env->CallFloatMethod(value, env->GetMethodID(number, "floatValue", "()F")); break;
            case 'D': values[i].d = is_char ? c : env->CallDoubleMethod(value, env->GetMethodID(number, "doubleValue", "()D")); break;
        }
        if (env->ExceptionCheck()) return env->PopLocalFrame(nullptr);
    }
    jmethodID id = env->FromReflectedMethod(method);
    jobject result = nullptr;
    switch (primitive_type(env, return_type)) {
        case 'V': env->CallNonvirtualVoidMethodA(receiver, owner, id, values.data()); break;
        case 'L': result = env->CallNonvirtualObjectMethodA(receiver, owner, id, values.data()); break;
#define BOX_RESULT(code, Type, wrapper, signature) \
        case code: { \
            auto value = env->CallNonvirtual##Type##MethodA(receiver, owner, id, values.data()); \
            if (!env->ExceptionCheck()) { \
                auto box = env->FindClass("java/lang/" wrapper); \
                auto factory = env->GetStaticMethodID(box, "valueOf", "(" signature ")Ljava/lang/" wrapper ";"); \
                result = env->CallStaticObjectMethod(box, factory, value); \
            } \
            break; \
        }
        BOX_RESULT('Z', Boolean, "Boolean", "Z")
        BOX_RESULT('B', Byte, "Byte", "B")
        BOX_RESULT('C', Char, "Character", "C")
        BOX_RESULT('S', Short, "Short", "S")
        BOX_RESULT('I', Int, "Integer", "I")
        BOX_RESULT('J', Long, "Long", "J")
        BOX_RESULT('F', Float, "Float", "F")
        BOX_RESULT('D', Double, "Double", "D")
#undef BOX_RESULT
    }
    return env->PopLocalFrame(result);
}
const JNINativeMethod methods[] = {
    {"nativeReady", "()Z", reinterpret_cast<void*>(ready)},
    {"nativeHook", "(Ljava/lang/reflect/Member;Ljava/lang/Object;Ljava/lang/reflect/Method;)Ljava/lang/reflect/Method;", reinterpret_cast<void*>(hook)},
    {"nativeDeoptimize", "(Ljava/lang/reflect/Member;)Z", reinterpret_cast<void*>(deoptimize)},
    {"nativeAllocateInstance", "(Ljava/lang/Class;)Ljava/lang/Object;", reinterpret_cast<void*>(allocate_instance)},
    {"nativeClassInitializer", "(Ljava/lang/Class;)Ljava/lang/reflect/Method;", reinterpret_cast<void*>(class_initializer)},
    {"nativeInvokeSpecial", "(Ljava/lang/reflect/Method;Ljava/lang/Class;Ljava/lang/Object;[Ljava/lang/Object;[Ljava/lang/Class;Ljava/lang/Class;)Ljava/lang/Object;", reinterpret_cast<void*>(invoke_special)},
};
}

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    auto bridge = env->FindClass("top/niunaijun/blackbox/xposed/NativeBridge");
    if (!bridge || env->RegisterNatives(bridge, methods, sizeof(methods) / sizeof(methods[0])) != JNI_OK)
        return JNI_ERR;
    art_handle = xdl_open("libart.so", XDL_DEFAULT);
    if (!art_handle) {
        report_initialization_failure(env, bridge, "xdl_open(libart.so) failed; cannot resolve ART symbols");
        env->DeleteLocalRef(bridge);
        return JNI_VERSION_1_6; // Java reports failure, not a fake loaded state.
    }
    try {
        lsplant::InitInfo info{
            .inline_hooker = [](void* target, void* replacement) -> void* {
                void* original = nullptr;
                return DobbyHook(target, replacement, &original) == RT_SUCCESS ? original : nullptr;
            },
            .inline_unhooker = [](void* target) { return DobbyDestroy(target) == RT_SUCCESS; },
            .art_symbol_resolver = [](auto name) { return resolve(name, false); },
            .art_symbol_prefix_resolver = [](auto name) { return resolve(name, true); },
        };
        initialized = lsplant::Init(env, info);
        if (!initialized) {
            // Init returns false (no throw) when it cannot verify/patch ART — most often because the
            // process runs under ARM binary translation (x86 emulator) so Dobby cannot hook the real ART.
            if (!env->ExceptionCheck()) report_initialization_failure(env, bridge,
                    "lsplant::Init returned false; inline ART hooks unavailable (verify on a native ARM device)");
        }
    } catch (...) {
        initialized = false;
        if (!env->ExceptionCheck()) report_initialization_failure(env, bridge, "LSPlant initialization failed");
    }
    if (env->ExceptionCheck()) {
        auto failure = env->ExceptionOccurred();
        env->ExceptionClear();
        report_initialization_failure(env, bridge, "Java exception during LSPlant initialization", failure);
        if (failure != nullptr) env->DeleteLocalRef(failure);
        initialized = false;
    }
    env->DeleteLocalRef(bridge);
    return JNI_VERSION_1_6;
}
