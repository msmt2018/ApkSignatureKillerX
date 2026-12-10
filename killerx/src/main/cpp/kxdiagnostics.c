#include <jni.h>
#include <errno.h>
#include <stdio.h>
#include <string.h>
#include <sys/utsname.h>
#include <unistd.h>

/*
 * Isolated, read-only runtime diagnostics JNI entry point.
 * This translation unit intentionally has no dependency on libkillerx and
 * performs no process interception, syscall rewriting, or state mutation.
 */

JNIEXPORT jstring JNICALL
Java_com_killerx_RuntimeDiagnostics_nativeGetNativeRuntimeInfo(
        JNIEnv *env, jobject /* this */) {
    struct utsname system_info;
    const long page_size = sysconf(_SC_PAGESIZE);
    const long clock_ticks = sysconf(_SC_CLK_TCK);
    const int uname_result = uname(&system_info);
    const int uname_errno = uname_result == 0 ? 0 : errno;

    char output[768];
    int written;

    if (uname_result == 0) {
        written = snprintf(
                output, sizeof(output),
                "{\"pid\":%ld,\"pageSizeBytes\":%ld,"
                "\"clockTicksPerSecond\":%ld,"
                "\"sysname\":\"%.128s\",\"release\":\"%.128s\","
                "\"machine\":\"%.128s\",\"unameErrno\":0}",
                (long)getpid(), page_size > 0 ? page_size : 0,
                clock_ticks > 0 ? clock_ticks : 0,
                system_info.sysname, system_info.release, system_info.machine);
    } else {
        written = snprintf(
                output, sizeof(output),
                "{\"pid\":%ld,\"pageSizeBytes\":%ld,"
                "\"clockTicksPerSecond\":%ld,\"unameErrno\":%d}",
                (long)getpid(), page_size > 0 ? page_size : 0,
                clock_ticks > 0 ? clock_ticks : 0, uname_errno);
    }

    if (written < 0 || (size_t)written >= sizeof(output)) {
        return (*env)->NewStringUTF(
                env, "{\"error\":\"diagnostic output truncated\"}");
    }

    return (*env)->NewStringUTF(env, output);
}
