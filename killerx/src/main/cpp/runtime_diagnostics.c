#include <jni.h>
#include <stdint.h>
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
    int uname_result = uname(&system_info);
    long page_size = sysconf(_SC_PAGESIZE);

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

    char json[768];
    int written = snprintf(
        json, sizeof(json),
        "{\"pid\":%ld,\"uid\":%ld,\"pointerBits\":%u,"
        "\"pageSizeBytes\":%ld,\"compileAbi\":\"%s\","
        "\"unameAvailable\":%s,\"sysname\":\"%s\","
        "\"kernelRelease\":\"%s\",\"machine\":\"%s\"}",
        (long) getpid(),
        (long) getuid(),
        (unsigned) (sizeof(void *) * 8U),
        page_size > 0 ? page_size : 0L,
        compile_abi,
        uname_result == 0 ? "true" : "false",
        uname_result == 0 ? system_info.sysname : "",
        uname_result == 0 ? system_info.release : "",
        uname_result == 0 ? system_info.machine : ""
    );

    if (written < 0 || (size_t) written >= sizeof(json)) {
        return (*env)->NewStringUTF(env, "{\"error\":\"native_json_overflow\"}");
    }
    return (*env)->NewStringUTF(env, json);
}
