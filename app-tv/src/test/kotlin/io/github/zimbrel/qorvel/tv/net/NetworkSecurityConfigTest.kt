package io.github.zimbrel.qorvel.tv.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Checks the TLS files of Android 7 support without a device: Android 7.0 lacks ISRG Root X1, so
 * the network security config adds both ISRG roots to the system anchors, and it must keep plain
 * HTTP allowed since it overrides the manifest's usesCleartextTraffic.
 *
 * Reads the module's sources; Gradle runs unit tests from the module directory.
 */
class NetworkSecurityConfigTest {

    private val mainDir = File("src/main")

    @Test
    fun baseConfigKeepsCleartextAndAddsIsrgRootsToSystemAnchors() {
        val root = parse(File(mainDir, "res/xml/network_security_config.xml"))
        val baseConfig = root.children("base-config").single()
        assertEquals("true", baseConfig.getAttribute("cleartextTrafficPermitted"))
        val sources = baseConfig.children("trust-anchors").single().children("certificates").map { it.getAttribute("src") }
        assertEquals(setOf("system", "@raw/isrg_root_x1", "@raw/isrg_root_x2"), sources.toSet())
    }

    @Test
    fun manifestDeclaresConfigAndApplication() {
        val application = parse(File(mainDir, "AndroidManifest.xml")).children("application").single()
        assertEquals("@xml/network_security_config", application.getAttributeNS(ANDROID_NS, "networkSecurityConfig"))
        assertEquals(".QorvelApplication", application.getAttributeNS(ANDROID_NS, "name"))
    }

    @Test
    fun bundledRootsMatchPublishedFingerprints() {
        mapOf("isrg_root_x1.pem" to ISRG_ROOT_X1_SHA256, "isrg_root_x2.pem" to ISRG_ROOT_X2_SHA256).forEach { (name, expected) ->
            val cert = File(mainDir, "res/raw/$name").inputStream().use {
                CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
            }
            val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02X".format(it) }
            assertEquals("fingerprint of $name", expected, digest)
            assertTrue("$name must be a self-signed root", cert.subjectX500Principal == cert.issuerX500Principal)
        }
    }

    private fun parse(file: File): Element {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    private fun Element.children(tag: String): List<Element> {
        val nodes = childNodes
        return (0 until nodes.length).map { nodes.item(it) }.filterIsInstance<Element>().filter { it.tagName == tag }
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

        // Published at https://letsencrypt.org/certificates/, cross-checked with the Mozilla store.
        const val ISRG_ROOT_X1_SHA256 = "96BCEC06264976F37460779ACF28C5A7CFE8A3C0AAE11A8FFCEE05C0BDDF08C6"
        const val ISRG_ROOT_X2_SHA256 = "69729B8E15A86EFC177A57AFB7171DFC64ADD28C2FCA8CF1507E34453CCB1470"
    }
}
