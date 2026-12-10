package com.killerx

import android.content.Context
import android.os.Build
import android.os.Process
import android.system.Os
import android.system.OsConstants
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Read-only snapshot of this process' Android and native runtime state.
 *
 * This API deliberately does not install hooks, modify /proc output, alter
 * syscall results, or change process state. It is intended for diagnostics
 * in applications and test builds that the caller owns or is authorized to
 * inspect.
 */
object RuntimeDiagnostics {

    private const val MAX_MAP_LINES = 4096

    // Deliberately load the isolated diagnostics library, never libkillerx.
    private val nativeLibraryAvailable: Boolean by lazy {
        runCatching { System.loadLibrary("kxdiagnostics") }.isSuccess
    }

    @JvmStatic
    private external fun nativeGetNativeRuntimeInfo(): String

    data class NativeMapping(
        val library: String,
        val permissions: String,
        val count: Int,
    )

    data class Snapshot(
        val pid: Int,
        val uid: Int,
        val packageName: String,
        val sdkInt: Int,
        val release: String,
        val supportedAbis: List<String>,
        val pageSizeBytes: Long?,
        val threadCount: Int?,
        val residentSetKb: Long?,
        val nativeLibraryDir: String?,
        val nativeRuntimeInfo: String?,
        val mapsLinesRead: Int,
        val mapsTruncated: Boolean,
        val nativeMappings: List<NativeMapping>,
        val errors: Map<String, String>,
    ) {
        /** Stable, machine-readable representation suitable for bug reports. */
        fun toJson(): String {
            val mappings = JSONArray()
            nativeMappings.forEach { mapping ->
                mappings.put(
                    JSONObject()
                        .put("library", mapping.library)
                        .put("permissions", mapping.permissions)
                        .put("count", mapping.count)
                )
            }

            val errorObject = JSONObject()
            errors.forEach { (key, value) -> errorObject.put(key, value) }

            return JSONObject()
                .put("pid", pid)
                .put("uid", uid)
                .put("packageName", packageName)
                .put("sdkInt", sdkInt)
                .put("release", release)
                .put("supportedAbis", JSONArray(supportedAbis))
                .put("pageSizeBytes", pageSizeBytes ?: JSONObject.NULL)
                .put("threadCount", threadCount ?: JSONObject.NULL)
                .put("residentSetKb", residentSetKb ?: JSONObject.NULL)
                .put("nativeLibraryDir", nativeLibraryDir ?: JSONObject.NULL)
                .put("nativeRuntimeInfo", nativeRuntimeInfo ?: JSONObject.NULL)
                .put("mapsLinesRead", mapsLinesRead)
                .put("mapsTruncated", mapsTruncated)
                .put("nativeMappings", mappings)
                .put("errors", errorObject)
                .toString()
        }
    }

    /**
     * Captures a bounded snapshot. Individual collection failures are reported
     * in Snapshot.errors; one unavailable /proc field does not abort capture.
     */
    @JvmStatic
    fun capture(context: Context): Snapshot {
        val app = context.applicationContext ?: context
        val errors = linkedMapOf<String, String>()

        val pageSize = captureValue("pageSize", errors) {
            Os.sysconf(OsConstants._SC_PAGESIZE)
        }
        val threadCount = captureValue("threadCount", errors) {
            File("/proc/self/task").list()?.size
                ?: error("Unable to list /proc/self/task")
        }
        val residentSetKb = captureValue("residentSetKb", errors) {
            readStatusValue("VmRSS")
                ?: error("VmRSS is absent from /proc/self/status")
        }
        val nativeRuntimeInfo = captureValue("nativeRuntimeInfo", errors) {
            check(nativeLibraryAvailable) { "kxdiagnostics library is unavailable" }
            nativeGetNativeRuntimeInfo()
        }
        val (mappings, mapsLinesRead, mapsTruncated) = captureMappings(errors)

        return Snapshot(
            pid = Process.myPid(),
            uid = Process.myUid(),
            packageName = app.packageName,
            sdkInt = Build.VERSION.SDK_INT,
            release = Build.VERSION.RELEASE.orEmpty(),
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            pageSizeBytes = pageSize,
            threadCount = threadCount,
            residentSetKb = residentSetKb,
            nativeLibraryDir = app.applicationInfo.nativeLibraryDir,
            nativeRuntimeInfo = nativeRuntimeInfo,
            mapsLinesRead = mapsLinesRead,
            mapsTruncated = mapsTruncated,
            nativeMappings = mappings,
            errors = errors.toMap(),
        )
    }

    private inline fun <T> captureValue(
        key: String,
        errors: MutableMap<String, String>,
        block: () -> T,
    ): T? = try {
        block()
    } catch (t: Throwable) {
        errors[key] = t.javaClass.simpleName + ": " + (t.message ?: "no message")
        null
    }

    private fun readStatusValue(name: String): Long? {
        File("/proc/self/status").useLines { lines ->
            val prefix = "$name:"
            return lines.firstOrNull { it.startsWith(prefix) }
                ?.substringAfter(':')
                ?.trim()
                ?.substringBefore(' ')
                ?.toLongOrNull()
        }
    }

    private fun captureMappings(
        errors: MutableMap<String, String>,
    ): Triple<List<NativeMapping>, Int, Boolean> {
        val counts = linkedMapOf<Pair<String, String>, Int>()
        var linesRead = 0
        var truncated = false

        try {
            File("/proc/self/maps").bufferedReader().use { reader ->
                while (linesRead < MAX_MAP_LINES) {
                    val line = reader.readLine() ?: break
                    linesRead++

                    // maps columns: address perms offset dev inode [pathname]
                    val columns = line.trim().split(Regex("\\s+"), limit = 6)
                    if (columns.size < 6) continue
                    val path = columns[5].removeSuffix(" (deleted)")
                    if (!path.contains(".so")) continue

                    val library = path.substringAfterLast('/').ifBlank { path }
                    val key = library to columns[1]
                    counts[key] = (counts[key] ?: 0) + 1
                }

                if (reader.readLine() != null) truncated = true
            }
        } catch (t: Throwable) {
            errors["nativeMappings"] =
                t.javaClass.simpleName + ": " + (t.message ?: "no message")
        }

        val mappings = counts.map { (key, count) ->
            NativeMapping(
                library = key.first,
                permissions = key.second,
                count = count,
            )
        }.sortedWith(compareBy(NativeMapping::library, NativeMapping::permissions))

        return Triple(mappings, linesRead, truncated)
    }
}
