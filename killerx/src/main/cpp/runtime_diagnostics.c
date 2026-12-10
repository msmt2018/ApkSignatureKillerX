#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/types.h>
#include <sys/utsname.h>
#include <unistd.h>

/*
 * Isolated read-only diagnostics library.
 *
 * Keep this target separate from libkillerx: loading libkillerx currently
 * executes legacy constructor code with process-wide side effects.
 */

struct json_writer {
    char *buffer;
    size_t capacity;
    size_t length;
    int failed;
};

static void append_bytes(struct json_writer *writer, const char *value, size_t size) {
    if (writer->failed || size >= writer->capacity - writer->length) {
        writer->failed = 1;
        return;
    }
    memcpy(writer->buffer + writer->length, value, size);
    writer->length += size;
    writer->buffer[writer->length] = '\\0';
}

static void append_literal(struct json_writer *writer, const char *value) {
    append_bytes(writer, value, strlen(value));
}

/* Escape JSON strings instead of interpolating kernel-provided text directly. */
static void append_json_string(struct json_writer *writer, const char *value) {
    static const char hex[] = "0123456789abcdef";
    append_literal(writer, "\\\"");
    if (value != NULL) {
        for (const unsigned char *p = (const unsigned char *) value; *p; ++p) {
            char escaped[6];
            switch (*p) {
                case '"': append_literal(writer, "\\\\""); break;
                case '\\\\': append_literal(writer, "\\\\\\\\"); break;
                case '\\b': append_literal(writer, "\\\\b"); break;
                case '\\f': append_literal(writer, "\\\\f"); break;
                case '\\n': append_literal(writer, "\\\\n"); break;
                case '\\r': append_literal(writer, "\\\\r"); break;
                case '\\t': append_literal(writer, "\\\\t"); break;
                default:
                    if (*p < 0x20) {
                        escaped[0] = '\\\\';
                        escaped[1] = 'u';
                        escaped[2] = '0';
                        escaped[3] = '0';
                        escaped[4] = hex[*p >> 4];
                        escaped[5] = hex[*p & 0x0f];
                        append_bytes(writer, escaped, sizeof(escaped));
                    } else {
                        append_bytes(writer, (const char *) p, 1);
                    }
            }
            if (writer->failed) return;
        }
    }
    append_literal(writer, "\\\"");
}

JNIEXPORT jstring JNICALL
Java_com_killerx_RuntimeDiagnostics_nativeGetNativeRuntimeInfo(
        JNIEnv *env, jobject instance) {
    (void) instance;

    struct utsname system_info;
    memset(&system_info, 0, sizeof(system_info));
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

    char json[1024] = {0};
    struct json_writer writer = {
        .buffer = json,
        .capacity = sizeof(json),
        .length = 0,
        .failed = 0
    };

    char number[96];
    int written = snprintf(number, sizeof(number),
            "{\\"pid\\":%ld,\\"uid\\":%ld,\\"pointerBits\\":%u,"
            "\\"pageSizeBytes\\":%ld,\\"pageSizeAvailable\\":%s,"
            "\\"compileAbi\\":",
            (long) getpid(),
            (long) getuid(),
            (unsigned) (sizeof(void *) * 8U),
            page_size > 0 ? page_size : 0L,
            page_size > 0 ? "true" : "false");

    if (written < 0 || (size_t) written >= sizeof(number)) {
        return (*env)->NewStringUTF(env, "{\\"error\\":\\"native_format_error\\"}");
    }

    append_bytes(&writer, number, (size_t) written);
    append_json_string(&writer, compile_abi);
    append_literal(&writer, ",\\"unameAvailable\\":");
    append_literal(&writer, uname_result == 0 ? "true" : "false");
    append_literal(&writer, ",\\"sysname\\":");
    append_json_string(&writer, uname_result == 0 ? system_info.sysname : "");
    append_literal(&writer, ",\\"kernelRelease\\":");
    append_json_string(&writer, uname_result == 0 ? system_info.release : "");
    append_literal(&writer, ",\\"machine\\":");
    append_json_string(&writer, uname_result == 0 ? system_info.machine : "");
    append_literal(&writer, "}");

    if (writer.failed) {
        return (*env)->NewStringUTF(env, "{\\"error\\":\\"native_json_overflow\\"}");
    }
    return (*env)->NewStringUTF(env, json);
}
