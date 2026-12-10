package com.killerx.demo.diagnostics

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/**
 * Read-only snapshot of Android-reported package signing metadata.
 *
 * This is diagnostic evidence, not an authorization decision. Values observed
 * inside the app process are not an independent trust root.
 */
data class SigningEvidence(
    val packageName: String,
    val apiLevel: Int,
    val schemeVersion: Int?,
    val hasMultipleSigners: Boolean?,
    val currentSignerSha256: List<String>,
    val signingHistorySha256: List<String>,
    val source: String = "PackageManager",
    val status: Status,
    val limitation: String? = null
) {
    enum class Status { OBSERVED, PARTIAL, UNSUPPORTED, FAILED }
}

object SigningEvidenceCollector {

    /**
     * Collects certificate SHA-256 fingerprints without modifying PackageInfo,
     * SigningInfo, certificate bytes, or cryptographic results.
     */
    fun collect(context: Context, packageName: String = context.packageName): SigningEvidence {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return collectLegacy(context, packageName)
        }

        return try {
            val info = getPackageInfo(context.packageManager, packageName)
            val signingInfo = info.signingInfo
                ?: return empty(packageName, SigningEvidence.Status.PARTIAL,
                    "SigningInfo unavailable for this package")

            val current = signingInfo.apkContentsSigners
                ?.mapNotNull { cert -> fingerprint(cert.toByteArray()) }
                .orEmpty()

            val history = if (signingInfo.hasMultipleSigners()) {
                emptyList()
            } else {
                signingInfo.signingCertificateHistory
                    ?.mapNotNull { cert -> fingerprint(cert.toByteArray()) }
                    .orEmpty()
            }

            val complete = current.isNotEmpty() &&
                (signingInfo.hasMultipleSigners() || history.isNotEmpty())

            SigningEvidence(
                packageName = packageName,
                apiLevel = Build.VERSION.SDK_INT,
                // Android SigningInfo does not expose the APK signing-scheme version.
                // Keep this null rather than inferring v1/v2/v3 from signer metadata.
                schemeVersion = null,
                hasMultipleSigners = signingInfo.hasMultipleSigners(),
                currentSignerSha256 = current,
                signingHistorySha256 = history,
                status = if (complete) SigningEvidence.Status.OBSERVED
                    else SigningEvidence.Status.PARTIAL,
                limitation = when {
                    !complete -> "One or more signer fields were unavailable"
                    else -> "SigningInfo does not expose the APK signing-scheme version"
                }
            )
        } catch (t: PackageManager.NameNotFoundException) {
            empty(packageName, SigningEvidence.Status.FAILED, "Package not found")
        } catch (t: SecurityException) {
            empty(packageName, SigningEvidence.Status.FAILED, "Package visibility or permission restriction")
        } catch (t: Throwable) {
            empty(packageName, SigningEvidence.Status.FAILED,
                "Collection failed: ${t.javaClass.simpleName}")
        }
    }

    @Suppress("DEPRECATION")
    private fun collectLegacy(context: Context, packageName: String): SigningEvidence {
        return try {
            val info = getLegacyPackageInfo(context.packageManager, packageName)
            val signatures = info.signatures.orEmpty()
            val fingerprints = signatures.mapNotNull { fingerprint(it.toByteArray()) }
            SigningEvidence(
                packageName = packageName,
                apiLevel = Build.VERSION.SDK_INT,
                schemeVersion = null,
                hasMultipleSigners = if (fingerprints.isEmpty()) null else fingerprints.size > 1,
                currentSignerSha256 = fingerprints,
                signingHistorySha256 = emptyList(),
                status = if (fingerprints.isEmpty()) SigningEvidence.Status.PARTIAL
                    else SigningEvidence.Status.OBSERVED,
                limitation = "Legacy signatures API; signer rotation history and scheme version unavailable"
            )
        } catch (t: Throwable) {
            empty(packageName, SigningEvidence.Status.FAILED,
                "Legacy collection failed: ${t.javaClass.simpleName}")
        }
    }

    @Suppress("DEPRECATION")
    private fun getPackageInfo(pm: PackageManager, packageName: String): PackageInfo {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(
                PackageManager.GET_SIGNING_CERTIFICATES.toLong()
            ))
        } else {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        }
    }

    @Suppress("DEPRECATION")
    private fun getLegacyPackageInfo(pm: PackageManager, packageName: String): PackageInfo {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(
                PackageManager.GET_SIGNATURES.toLong()
            ))
        } else {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
        }
    }

    private fun fingerprint(certificate: ByteArray): String? = try {
        MessageDigest.getInstance("SHA-256")
            .digest(certificate)
            .joinToString(separator = "") { byte -> "%02x".format(byte) }
    } catch (_: Throwable) {
        null
    }

    private fun empty(
        packageName: String,
        status: SigningEvidence.Status,
        limitation: String
    ) = SigningEvidence(
        packageName = packageName,
        apiLevel = Build.VERSION.SDK_INT,
        schemeVersion = null,
        hasMultipleSigners = null,
        currentSignerSha256 = emptyList(),
        signingHistorySha256 = emptyList(),
        status = status,
        limitation = limitation
    )
}
