package io.github.zimbrel.qorvel.tv.update

import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSigningInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
class AndroidApkInspectorTest {

    @Test
    fun beforeApi28TheOnlySignatureNamesTheCertificate() {
        val identity = identityOf(legacy(CERT_A), sdkInt = 24)

        assertEquals(ApkIdentity(PACKAGE, 32, sha256Of(CERT_A)), identity)
    }

    @Test
    fun beforeApi28SeveralSignaturesOrNoneGiveNoCertificate() {
        assertNull(identityOf(legacy(CERT_A, CERT_B), sdkInt = 24)?.certificateSha256)
        assertNull(identityOf(legacy(), sdkInt = 24)?.certificateSha256)
        assertNull(identityOf(packageInfo(), sdkInt = 24)?.certificateSha256)
    }

    @Test
    fun fromApi28OneSignerWithoutHistoryNamesTheCertificate() {
        val info = packageInfo().apply { signingInfo = signingInfo(history = emptyList(), signers = listOf(CERT_A)) }

        assertEquals(ApkIdentity(PACKAGE, 32, sha256Of(CERT_A)), identityOf(info, sdkInt = 37))
    }

    @Test
    fun fromApi28SeveralSignersOrARotationGiveNoCertificate() {
        val multiple = packageInfo().apply { signingInfo = signingInfo(history = emptyList(), signers = listOf(CERT_A, CERT_B)) }
        val rotated = packageInfo().apply { signingInfo = signingInfo(history = listOf(CERT_A, CERT_B), signers = listOf(CERT_B)) }

        assertNull(identityOf(multiple, sdkInt = 37)?.certificateSha256)
        assertNull(identityOf(rotated, sdkInt = 37)?.certificateSha256)
    }

    @Test
    fun fromApi28AMissingSigningInfoFallsBackOnTheSignatures() {
        assertEquals(sha256Of(CERT_A), identityOf(legacy(CERT_A), sdkInt = 37)?.certificateSha256)
        assertNull(identityOf(packageInfo(), sdkInt = 37)?.certificateSha256)
    }

    @Test
    fun fromApi28TheLongVersionCodeIsRead() {
        val info = legacy(CERT_A).apply { longVersionCode = 4_000_000_032L }

        assertEquals(4_000_000_032L, identityOf(info, sdkInt = 37)?.versionCode)
    }

    @Test
    fun aPackageInfoWithoutPackageNameIsIllegible() {
        assertNull(identityOf(PackageInfo(), sdkInt = 37))
    }

    private fun packageInfo() = PackageInfo().apply {
        packageName = PACKAGE
        @Suppress("DEPRECATION")
        versionCode = 32
        longVersionCode = 32
    }

    @Suppress("DEPRECATION")
    private fun legacy(vararg certificates: ByteArray) =
        packageInfo().apply { signatures = certificates.map(::Signature).toTypedArray() }

    // Robolectric's SigningInfo keeps nothing through its public constructor: set through its shadow.
    private fun signingInfo(history: List<ByteArray>, signers: List<ByteArray>) = SigningInfo().also {
        val shadow = Shadow.extract<ShadowSigningInfo>(it)
        shadow.setSignatures(signers.map(::Signature).toTypedArray())
        if (history.isNotEmpty()) shadow.setPastSigningCertificates(history.map(::Signature).toTypedArray())
    }

    private companion object {
        const val PACKAGE = "io.github.zimbrel.qorvel"
        val CERT_A = ByteArray(300) { it.toByte() }
        val CERT_B = ByteArray(300) { (it * 7).toByte() }

        fun sha256Of(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
