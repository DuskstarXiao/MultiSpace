#include "path_mapper.h"

#include <jni.h>
#include <string>

namespace multispace {
void installIoRedirectHooks();
void installPropertyHooks();
int preloadAndHookLibrary(const std::string& soPath);
int hookMappedTargetElfs(const std::string& pathFilter);
} // namespace multispace

static std::string jstringToStd(JNIEnv* env, jstring jstr) {
    if (jstr == nullptr) return "";
    const char* chars = env->GetStringUTFChars(jstr, nullptr);
    if (chars == nullptr) return "";
    std::string result(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return result;
}

extern "C" {

JNIEXPORT void JNICALL
Java_com_multispace_engine_NativeEngine_nativeInitHooks(JNIEnv*, jclass) {
    multispace::installIoRedirectHooks();
    multispace::installPropertyHooks();
}

JNIEXPORT void JNICALL
Java_com_multispace_engine_NativeEngine_nativeClearRules(JNIEnv*, jclass) {
    multispace::PathMapper::instance().clearAll();
}

JNIEXPORT void JNICALL
Java_com_multispace_engine_NativeEngine_nativeAddRedirectRule(
    JNIEnv* env, jclass, jstring srcPrefix, jstring dstPrefix
) {
    multispace::PathMapper::instance().addRedirectRule(
        jstringToStd(env, srcPrefix),
        jstringToStd(env, dstPrefix)
    );
}

JNIEXPORT void JNICALL
Java_com_multispace_engine_NativeEngine_nativeAddWhitelist(JNIEnv* env, jclass, jstring prefix) {
    multispace::PathMapper::instance().addWhitelistPrefix(jstringToStd(env, prefix));
}

JNIEXPORT void JNICALL
Java_com_multispace_engine_NativeEngine_nativeSetPropertyOverride(
    JNIEnv* env, jclass, jstring key, jstring value
) {
    multispace::PropertyMapper::instance().setOverride(
        jstringToStd(env, key),
        jstringToStd(env, value)
    );
}

JNIEXPORT void JNICALL
Java_com_multispace_engine_NativeEngine_nativeClearPropertyOverrides(JNIEnv*, jclass) {
    multispace::PropertyMapper::instance().clearAll();
}

JNIEXPORT jstring JNICALL
Java_com_multispace_engine_NativeEngine_nativeResolvePath(JNIEnv* env, jclass, jstring path) {
    std::string in = jstringToStd(env, path);
    std::string mapped;
    const char* actual = multispace::PathMapper::instance().redirect(in.c_str(), mapped);
    return env->NewStringUTF(actual != nullptr ? actual : "");
}

JNIEXPORT jint JNICALL
Java_com_multispace_engine_NativeEngine_nativePreloadAndHookLibrary(JNIEnv* env, jclass, jstring soPath) {
    return static_cast<jint>(multispace::preloadAndHookLibrary(jstringToStd(env, soPath)));
}

JNIEXPORT jint JNICALL
Java_com_multispace_engine_NativeEngine_nativeHookMappedLibraries(JNIEnv* env, jclass, jstring pathFilter) {
    return static_cast<jint>(multispace::hookMappedTargetElfs(jstringToStd(env, pathFilter)));
}

} // extern "C"
