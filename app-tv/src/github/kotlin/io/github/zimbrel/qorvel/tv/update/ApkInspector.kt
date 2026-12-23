package io.github.zimbrel.qorvel.tv.update

import android.annotation.SuppressLint
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * What an APK says of itself. [certificateSha256] is the lowercase hexadecimal SHA-256 of its one
 * signing certificate, null when it has none, several signers or a rotation history (not planned).
 */
data class ApkIdentity(val packageName: String, val versionCode: Long, val certificateSha256: String?)

/** Reads the identity of a downloaded archive and of the installed app; null when illegible. */
interface ApkInspector {
    fun archive(file: File): ApkIdentity?
    fun installed(): ApkIdentity?
}

/**
 * [ApkInspector] over the [PackageManager]: `GET_SIGNING_CERTIFICATES` from API 28, `GET_SIGNATURES`
 * before (the only flag Android 7 to 8.1 have), both from API 28 so that `signatures` stands in when
 * an archive comes back without `signingInfo`.
 */
class AndroidApkInspector(
    private val packageManager: PackageManager,
    private val packageName: String,
) : ApkInspector {
    override fun archive(file: File): ApkIdentity? =
        packageManager.getPackageArchiveInfo(file.path, signatureFlags())?.let { identityOf(it, Build.VERSION.SDK_INT) }

    override fun installed(): ApkIdentity? = try {
        identityOf(packageManager.getPackageInfo(packageName, signatureFlags()), Build.VERSION.SDK_INT)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    @Suppress("DEPRECATION")
    private fun signatureFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNATURES
        }
}

/** The identity [info] carries, read the way API [sdkInt] fills it; null without a package name. */
internal fun identityOf(info: PackageInfo, sdkInt: Int): ApkIdentity? {
    val name = info.packageName ?: return null
    return ApkIdentity(name, versionCodeOf(info, sdkInt), certificatesOf(info, sdkInt)?.singleOrNull()?.sha256())
}

// One certificate per signer, or the rotation history: anything but exactly one is a refusal.
@SuppressLint("NewApi")
@Suppress("DEPRECATION")
private fun certificatesOf(info: PackageInfo, sdkInt: Int): List<Signature>? {
    val signingInfo = if (sdkInt >= Build.VERSION_CODES.P) info.signingInfo else null
    return when {
        signingInfo == null -> info.signatures?.toList()
        signingInfo.hasMultipleSigners() -> null
        else -> signingInfo.signingCertificateHistory?.toList()
    }
}

private fun Signature.sha256(): String =
    MessageDigest.getInstance("SHA-256").digest(toByteArray()).joinToString("") { "%02x".format(it) }
