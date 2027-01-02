package io.github.zimbrel.qorvel.tv.ui.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Every text of module :resources exists in the five languages, with the same placeholders.
 * Reads the XML sources, not the generated code: a key missing in one language would otherwise only
 * show up as an English text on a German screen.
 */
class ResourcesParityTest {

    private val root = File(checkNotNull(System.getProperty("qorvel.composeResources")) { "qorvel.composeResources is not set" })

    private val languages = mapOf(
        "values" to read("values"),
        "values-fr" to read("values-fr"),
        "values-nl" to read("values-nl"),
        "values-de" to read("values-de"),
        "values-es" to read("values-es"),
    )

    private val reference = languages.getValue("values")

    @Test
    fun theFiveLanguagesAndNoOther() {
        val folders = root.listFiles { file -> file.isDirectory && file.name.startsWith("values") }.orEmpty().map { it.name }.toSet()
        assertEquals(languages.keys, folders)
    }

    @Test
    fun everyLanguageHasEveryKey() {
        assertTrue("no text in the fallback language", reference.strings.isNotEmpty())
        languages.forEach { (folder, texts) ->
            assertEquals("strings of $folder", reference.strings.keys, texts.strings.keys)
            assertEquals("plurals of $folder", reference.plurals.keys, texts.plurals.keys)
        }
    }

    @Test
    fun placeholdersMatchTheFallbackLanguage() {
        languages.forEach { (folder, texts) ->
            texts.strings.forEach { (key, text) ->
                assertEquals("$folder/$key", placeholders(reference.strings.getValue(key)), placeholders(text))
            }
            texts.plurals.forEach { (key, items) ->
                val expected = placeholders(reference.plurals.getValue(key).getValue("other"))
                items.forEach { (quantity, text) -> assertEquals("$folder/$key/$quantity", expected, placeholders(text)) }
            }
        }
    }

    /** Nobody is to take the PIN for more than it is. */
    @Test
    fun theHelpOfThePinSaysThatItIsAParentalLock() {
        val said = mapOf("values" to "parental lock", "values-fr" to "verrou parental", "values-nl" to "ouderlijk slot", "values-de" to "Kindersicherung", "values-es" to "bloqueo parental")
        languages.forEach { (folder, texts) ->
            val help = texts.strings["pin_help"].orEmpty()
            assertTrue("$folder: $help", said.getValue(folder) in help)
        }
    }

    /** Between the quotes of the language, as that of a profile; in French, none of them goes alone on a line. */
    @Test
    fun theNameOfASourceIsBetweenQuotes() {
        languages.forEach { (folder, texts) ->
            val (open, close) = checkNotNull(QUOTED.find(texts.strings.getValue("profiles_delete_ask"))).destructured
            val quoted = if (folder == "values-fr") "«\u00A0%1\$s\u00A0»" else "$open%1\$s$close"
            val told = NAMING_A_SOURCE.associateWith { texts.strings.getValue(it) } + texts.plurals.getValue("subscription_notice_ends")
            told.forEach { (key, text) -> assertTrue("$folder/$key: $text", quoted in text) }
        }
    }

    @Test
    fun everyPluralHasAnOtherForm() {
        languages.forEach { (folder, texts) ->
            texts.plurals.forEach { (key, items) -> assertTrue("$folder/$key has no 'other'", "other" in items) }
        }
    }

    @Test
    fun onlyPositionalPlaceholders() {
        // Compose Multiplatform replaces %1$s and %1$d only: a bare %s or %d would reach the screen as is.
        languages.forEach { (folder, texts) ->
            (texts.strings.mapValues { listOf(it.value) } + texts.plurals.mapValues { it.value.values.toList() }).forEach { (key, values) ->
                values.forEach { text ->
                    assertEquals("$folder/$key: '$text'", text.count { it == '%' }, POSITIONAL.findAll(text).count())
                }
            }
        }
    }

    private fun placeholders(text: String): Set<String> = POSITIONAL.findAll(text).map { it.value }.toSet()

    private fun read(folder: String): Texts {
        val file = root.resolve("$folder/strings.xml")
        if (!file.isFile) return Texts(emptyMap(), emptyMap())
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val strings = document.getElementsByTagName("string").elements().associate { it.getAttribute("name") to it.textContent }
        val plurals = document.getElementsByTagName("plurals").elements().associate { plural ->
            plural.getAttribute("name") to plural.getElementsByTagName("item").elements().associate { it.getAttribute("quantity") to it.textContent }
        }
        return Texts(strings, plurals)
    }

    private fun org.w3c.dom.NodeList.elements(): List<Element> = (0 until length).map { item(it) as Element }

    private class Texts(val strings: Map<String, String>, val plurals: Map<String, Map<String, String>>)

    private companion object {
        val QUOTED = Regex("""(\S\s?)%1[$]s(\s?\S)""")
        val NAMING_A_SOURCE = listOf(
            "source_secrets_message", "sources_delete_ask", "sources_move_ask", "source_move_message", "sources_guide_announced", "sources_guides_of",
            "sources_replace_ask", "subscription_notice_today",
            "source_gone", "sources_delete_apart", "hidden_items_in_source", "child_source_added", "vault_backup_brought_back",
        )
        val POSITIONAL = Regex("""%\d+\$[sd]""")
    }
}
