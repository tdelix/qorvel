package io.github.zimbrel.qorvel.tv.channels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The header's sign and name are the paths of the launcher icon and of the TV banner, in the same colours:
 * drawn apart, they would drift from one another with the next change of the logo.
 */
class BrandResourcesTest {

    private val shared = File(checkNotNull(System.getProperty("qorvel.composeResources")) { "qorvel.composeResources is not set" }, "drawable")
    private val android = File("src/main/res/drawable")

    /** The attributes of each named path, by name. */
    private fun paths(file: File): Map<String, Map<String, String>> {
        assertTrue("$file exists", file.isFile)
        val document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("path")
        return (0 until nodes.length).map { nodes.item(it) as Element }.associate { path ->
            val attributes = (0 until path.attributes.length).map { path.attributes.item(it) }.associate { it.localName to it.nodeValue }
            attributes.getValue("name") to attributes - "name"
        }
    }

    private fun root(file: File): Element =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file).documentElement

    @Test
    fun theSignIsThatOfTheIconAndOfTheBanner() {
        val sign = paths(File(shared, "brand_sign.xml"))
        assertEquals(setOf("sign_bar", "sign_v"), sign.keys)
        val banner = paths(File(android, "banner.xml"))
        val icon = paths(File(android, "ic_launcher_foreground.xml"))
        listOf("sign_bar", "sign_v").forEach { name ->
            assertEquals("$name, as on the banner", banner.getValue(name), sign.getValue(name))
            assertEquals("$name, as on the icon", icon.getValue(name), sign.getValue(name))
        }
        assertEquals("brass, the stroke of the V included", setOf("#FFD9A441"), sign.values.flatMap { listOfNotNull(it["fillColor"], it["strokeColor"]) }.toSet())
    }

    @Test
    fun theNameIsThatOfTheBannerInOneColour() {
        val file = File(shared, "brand_name.xml")
        val name = paths(file)
        assertEquals(setOf("name"), name.keys)
        assertEquals(paths(File(android, "banner.xml")).getValue("name"), name.getValue("name"))
        assertEquals("#FFEAF0F7", name.getValue("name")["fillColor"])
        val vector = root(file)
        val ns = "http://schemas.android.com/apk/res/android"
        assertEquals("the name's own box", "159.82" to "33.86", vector.getAttributeNS(ns, "viewportWidth") to vector.getAttributeNS(ns, "viewportHeight"))
    }

    @Test
    fun noFontIsLoadedForTheBrand() {
        listOf("brand_sign.xml", "brand_name.xml").forEach { assertEquals(it, "vector", root(File(shared, it)).tagName) }
    }
}
