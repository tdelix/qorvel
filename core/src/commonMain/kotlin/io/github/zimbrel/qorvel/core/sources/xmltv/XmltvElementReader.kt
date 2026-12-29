package io.github.zimbrel.qorvel.core.sources.xmltv

import nl.adaptivity.xmlutil.EventType
import nl.adaptivity.xmlutil.XmlReader
import nl.adaptivity.xmlutil.xmlStreaming

/**
 * Reads one `<channel>` or `<programme>` element cut by [XmltvSplitter], with xmlutil's generic
 * pull parser. Gives null for an element that cannot be used: malformed XML, an unknown entity, a
 * channel without `id`, a programme without `channel` or with an unreadable `start`.
 */
internal object XmltvElementReader {

    fun read(text: String): XmltvElement? = try {
        // Entities expanded: `&amp;` lands in the text, and an unknown one fails instead of vanishing.
        val reader = xmlStreaming.newGenericReader(text, true)
        try {
            when (reader.nextTag().let { reader.localName }) {
                CHANNEL -> reader.readChannel()
                PROGRAMME -> reader.readProgramme()
                else -> null
            }
        } finally {
            reader.close()
        }
    } catch (_: Exception) {
        // The parser's messages quote the element: never kept.
        null
    }

    private fun XmlReader.readChannel(): XmltvChannel? {
        val id = attribute("id") ?: return null
        val names = mutableListOf<XmltvText>()
        var icon: String? = null
        forEachChild { child ->
            when (child) {
                "display-name" -> readText()?.let(names::add)
                "icon" -> {
                    icon = icon ?: attribute("src")
                    skipElement()
                }
                else -> skipElement()
            }
        }
        return XmltvChannel(id, names, icon)
    }

    private fun XmlReader.readProgramme(): XmltvProgramme? {
        val channel = attribute("channel") ?: return null
        val start = attribute("start")?.let(XmltvTime::parseUtcMillis) ?: return null
        val stop = attribute("stop")?.let(XmltvTime::parseUtcMillis)
        val titles = mutableListOf<XmltvText>()
        val subTitles = mutableListOf<XmltvText>()
        val descriptions = mutableListOf<XmltvText>()
        val categories = mutableListOf<XmltvText>()
        val ratings = mutableListOf<XmltvRating>()
        var icon: String? = null
        forEachChild { child ->
            when (child) {
                "title" -> readText()?.let(titles::add)
                "sub-title" -> readText()?.let(subTitles::add)
                "desc" -> readText()?.let(descriptions::add)
                "category" -> readText()?.let(categories::add)
                "rating" -> readRating()?.let(ratings::add)
                "icon" -> {
                    icon = icon ?: attribute("src")
                    skipElement()
                }
                else -> skipElement()
            }
        }
        return XmltvProgramme(channel, start, stop, titles, subTitles, descriptions, categories, ratings, icon)
    }

    private fun XmlReader.readRating(): XmltvRating? {
        val system = attribute("system")
        var value: String? = null
        forEachChild { child ->
            if (child == "value") value = value ?: readText()?.text else skipElement()
        }
        return value?.let { XmltvRating(system, it) }
    }

    // Calls [block] on each child element, positioned on its start; [block] reads it to its end.
    private inline fun XmlReader.forEachChild(block: (String) -> Unit) {
        while (true) {
            when (next()) {
                EventType.START_ELEMENT -> block(localName)
                EventType.END_ELEMENT, EventType.END_DOCUMENT -> return
                else -> Unit
            }
        }
    }

    // The text of the current element, trimmed, with its `lang`; null when empty. Nested elements are skipped.
    private fun XmlReader.readText(): XmltvText? {
        val lang = attribute("lang")
        val text = StringBuilder()
        while (true) {
            when (next()) {
                EventType.TEXT, EventType.CDSECT, EventType.ENTITY_REF, EventType.IGNORABLE_WHITESPACE -> text.append(this.text)
                EventType.START_ELEMENT -> skipElement()
                EventType.END_ELEMENT, EventType.END_DOCUMENT -> break
                else -> Unit
            }
        }
        val trimmed = text.trim()
        return if (trimmed.isEmpty()) null else XmltvText(trimmed.toString(), lang)
    }

    private fun XmlReader.skipElement() {
        var depth = 1
        while (depth > 0) {
            when (next()) {
                EventType.START_ELEMENT -> depth++
                EventType.END_ELEMENT -> depth--
                EventType.END_DOCUMENT -> return
                else -> Unit
            }
        }
    }

    private fun XmlReader.attribute(name: String): String? = getAttributeValue(null, name)?.trim()?.takeIf { it.isNotEmpty() }

    private const val CHANNEL = "channel"
    private const val PROGRAMME = "programme"
}
