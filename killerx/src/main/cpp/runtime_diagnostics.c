#include <jni.h>
#include <stdio.h>
#include <sys/types.h>
#include <sys/utsname.h>
#include <unistd.h>

/*
 * Isolated read-only diagnostics library.
 *
 * Keep this target separate from libkillerx: loading libkillerx currently
 * executes legacy constructor code with process-wide side effects.
 */

JNIEXPORT jstring JNICALL
Java_com_killerx_RuntimeDiagnostics_nativeGetNativeRuntimeInfo(
        JNIEnv *env, jobject instance) {
    (void) instance;

    struct utsname system_info;
    const int uname_result = uname(&system_info);
    const long page_size = sysconf(_SC_PAGESIZE);

#if defined(__aarch64__)
    const char *compile_abi = "arm64-v8a";
#elif defined(__arm__)
    const char *compile_abi = "armeabi-v7a";
#elif defined(__x86_64__)
    const char *compile_abi = "x86_64";
#elif defined(__i386__)
    const char *compile_abi = "x86";
#else
    const char *compile_abi = "unknown";
#endif

    /*
     * Only emit numeric values and compile-time ABI literals here. Kernel
     * strings are intentionally omitted rather than interpolated into JSON
     * without a platform JSON encoder.
     */
    char json[384];
    const int written = snprintf(
        json, sizeof(json),
        "{\"pid\":%ld,\"uid\":%ld,\"pointerBits\":%u,"
        "\"pageSizeBytes\":%ld,\"pageSizeAvailable\":%s,"
        "\"compileAbi\":\"%s\",\"unameAvailable\":%s}",
        (long) getpid(),
        (long) getuid(),
        (unsigned) (sizeof(void *) * 8U),
        page_size > 0 ? page_size : 0L,
        page_size > 0 ? "true" : "false",
        compile_abi,
        uname_result == 0 ? "true" : "false"
    );

    if (written < 0 || (size_t) written >= sizeof(json)) {
        return (*env)->NewStringUTF(env, "{\"error\":\"native_json_overflow\"}");
    }
    return (*env)->NewStringUTF(env, json);
}
