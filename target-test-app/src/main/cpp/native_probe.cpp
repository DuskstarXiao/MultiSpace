#include <cstring>
#include <fcntl.h>
#include <jni.h>
#include <string>
#include <sys/stat.h>
#include <sys/system_properties.h>
#include <unistd.h>

static const char* HARDCODED_NATIVE_FILE =
    "/data/data/com.multispace.targettest/files/native_note.txt";

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_multispace_targettest_NativeProbe_writeHardcodedNativeNote(
    JNIEnv* env, jclass, jstring text
) {
    const char* chars = env->GetStringUTFChars(text, nullptr);
    if (!chars) return JNI_FALSE;

    mkdir("/data/data/com.multispace.targettest/files", 0755);
    int fd = openat(AT_FDCWD, HARDCODED_NATIVE_FILE, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd < 0) {
        env->ReleaseStringUTFChars(text, chars);
        return JNI_FALSE;
    }
    ssize_t written = write(fd, chars, std::strlen(chars));
    close(fd);
    env->ReleaseStringUTFChars(text, chars);
    return written >= 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_multispace_targettest_NativeProbe_readHardcodedNativeNote(JNIEnv* env, jclass) {
    int fd = openat(AT_FDCWD, HARDCODED_NATIVE_FILE, O_RDONLY);
    if (fd < 0) {
        return env->NewStringUTF("(未写入)");
    }
    char buf[512] = {0};
    ssize_t n = read(fd, buf, sizeof(buf) - 1);
    close(fd);
    if (n <= 0) return env->NewStringUTF("(空)");
    buf[n] = '\0';
    return env->NewStringUTF(buf);
}

JNIEXPORT jstring JNICALL
Java_com_multispace_targettest_NativeProbe_readSystemProperty(JNIEnv* env, jclass, jstring key) {
    const char* k = env->GetStringUTFChars(key, nullptr);
    char val[PROP_VALUE_MAX] = {0};
    __system_property_get(k, val);
    env->ReleaseStringUTFChars(key, k);
    return env->NewStringUTF(val);
}

} // extern "C"
