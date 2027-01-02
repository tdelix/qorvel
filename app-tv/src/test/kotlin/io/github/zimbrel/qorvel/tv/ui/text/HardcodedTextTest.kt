package io.github.zimbrel.qorvel.tv.ui.text

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * No visible text is written in the Compose code of app-tv: it comes from `:resources`, in
 * the five languages. Android Lint's HardcodedText only reads XML layouts.
 */
class HardcodedTextTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun theRealSourcesOfAppTvHoldNoHardcodedText() {
        val root = File(HardcodedText.SOURCE_DIR)
        assertTrue("MainActivity.kt not read", HardcodedText.sources(root).any { it.name == "MainActivity.kt" })
        assertEquals(emptyList<String>(), HardcodedText.violations(root))
    }

    @Test
    fun aFaultyFileIsNamedWithItsLineAndItsText() {
        write("main/kotlin/Screen.kt", "@Composable\nfun Screen() {\n    Text(\"Bonjour\")\n}\n")

        val violation = HardcodedText.violations(tmp.root).single()

        assertTrue(violation, violation.startsWith("main/kotlin/Screen.kt:3:"))
        assertTrue(violation, violation.contains("\"Bonjour\""))
    }

    @Test
    fun everyShippedSourceSetIsReadAndNoTestOne() {
        val sets = listOf("main", "debug", "release", "test", "testDebug", "testRelease", "androidTest", "playerContract")
        sets.forEach { write("$it/kotlin/Screen.kt", """val a = Text("Bonjour")""") }

        assertEquals(
            listOf("debug", "main", "release"),
            HardcodedText.violations(tmp.root).map { it.substringBefore('/') },
        )
    }

    @Test
    fun aLiteralShownByATextCallIsFound() {
        assertFound("Bonjour", """Text("Bonjour")""")
        assertFound("Bonjour", """Text(text = "Bonjour", style = big)""")
        assertFound("Bonjour", "Text(\n    modifier = Modifier,\n    text =\n        \"Bonjour\",\n)")
        assertFound("Bonjour", """BasicText("Bonjour")""")
        assertFound("Bonjour", """val a = AnnotatedString("Bonjour")""")
        assertFound("Bonjour", "Text(\"\"\"Bonjour\"\"\")")
        assertFound("\\u00e9t\\u00e9", "Text(\"\\u00e9t\\u00e9\")")
        assertFound("Bonjour", "import androidx.tv.material3.Text as TvText\nval a = TvText(\"Bonjour\")")
    }

    @Test
    fun everyBranchOfAShownExpressionIsRead() {
        assertFound(listOf("Oui", "Non"), """Text(if (a) "Oui" else "Non")""")
        assertFound("Oui", """Text(if (a) ("Oui") else b)""")
        assertFound("Inconnu", """Text(if (a) (b ?: "Inconnu") else c)""")
        assertFound("Inconnu", """Text(name ?: "Inconnu")""")
        assertFound(listOf("Un", "Autre"), """Text(when (n) { 1 -> "Un" else -> "Autre" })""")
        assertFound("Inconnu", """Text(name.ifEmpty { "Inconnu" })""")
        assertFound("Bonjour", """Text(("Bonjour"))""")
        assertFound("Bonjour", """Text("Bonjour".uppercase())""")
    }

    @Test
    fun aTemplateIsReadOutsideAndInsideItsCode() {
        assertFound("\$n chaînes", "Text(\"\$n chaînes\")")
        assertFound("\${list.size} chaînes", "Text(\"\${list.size} chaînes\")")
        assertFound(listOf("Oui", "Non"), "Text(\"\${if (a) \"Oui\" else \"Non\"}\")")
    }

    @Test
    fun theTextAppendedToAnAnnotatedStringIsFound() {
        assertFound("Bonjour", """val a = buildAnnotatedString { withStyle(bold) { append("Bonjour") } }""")
        assertFound("Bonjour", """Text(buildAnnotatedString { append("Bonjour") })""")
        assertAdmitted("""val log = StringBuilder().append("started")""")
    }

    @Test
    fun aNamedLabelParameterOrPropertyIsRead() {
        assertFound("Sources", """Header(title = "Sources")""")
        assertFound("Fermer", """Icon(close, contentDescription = "Fermer")""")
        assertFound("Fermer", """Box(Modifier.semantics { contentDescription = "Fermer" })""")
        assertFound("Fermer", "semantics {\n    contentDescription =\n        \"Fermer\"\n    role = Role.Button\n}")
        assertFound(listOf("Oui", "Non"), "semantics {\n    stateDescription = if (on) \"Oui\"\n    else \"Non\"\n}")
        assertFound("Inconnu", "view.apply {\n    contentDescription = name\n        ?: \"Inconnu\"\n}")
    }

    @Test
    fun anAssignmentStopsAtTheEndOfItsStatement() {
        assertAdmitted("semantics {\n    contentDescription = name\n    log(\"started\")\n    \"key\"\n}")
        assertAdmitted("semantics { contentDescription = name; \"key\" }")
    }

    @Test
    fun aLabelGivenByPositionToAComposableOfTheSourcesIsFound() {
        write("main/Header.kt", "@Composable\nfun Header(tag: String, title: String, size: Map<Int, Int> = a) = Unit")
        write("main/Screen.kt", """val a = Header("tag", "Sources", sizes)""")
        write("main/Other.kt", """val a = Header("tag", stringResource(Res.string.sources))""")

        val violation = HardcodedText.violations(tmp.root).single()

        assertTrue(violation, violation.startsWith("main/Screen.kt:1:") && violation.contains("\"Sources\""))
    }

    @Test
    fun theDefaultValueOfALabelParameterIsFound() {
        assertFound("Sources", """@Composable fun <T> Header(item: T, title: String) = Unit; val a = Header<Int>(1, "Sources")""")
        assertFound("Sources", """@Composable fun RowScope.Header(tag: String = "tag", title: String = "Sources") = Unit""")
        assertAdmitted("""@Composable fun Text(text: String) = Unit""")
    }

    @Test
    fun aFormatArgumentOfAResourceIsShownAsIs() {
        assertFound(
            "le monde",
            "import org.jetbrains.compose.resources.stringResource\nval a = stringResource(Res.string.hello, \"le monde\")",
        )
        assertFound(
            "le monde",
            "import androidx.compose.ui.res.stringResource as androidText\nval a = androidText(R.string.app_name, \"le monde\")",
        )
        assertFound(
            "le monde",
            "import org.jetbrains.compose.resources.*\nval a = stringResource(Res.string.hello, \"le monde\")",
        )
        assertAdmitted("""val a = bundle.getString("key")""")
    }

    @Test
    fun bothStringResourcesAreAdmitted() {
        assertAdmitted(
            """
            import androidx.compose.ui.res.stringResource as androidStringResource
            import org.jetbrains.compose.resources.stringResource

            val a = Text(androidStringResource(R.string.app_name))
            val b = Text(stringResource(Res.string.source_load))
            val c = Text(pluralStringResource(Res.plurals.channels_count, n, n))
            """.trimIndent(),
        )
    }

    @Test
    fun anAndroidStringOtherThanTheAppNameIsFound() {
        // It would escape the five languages of :resources and their parity test.
        assertFound("R.string.welcome", """Text(androidStringResource(R.string.welcome))""")
        assertFound("R.string.ok", """val a = context.getString(android.R.string.ok)""")
    }

    @Test
    fun symbolsDigitsAndTheBrandAreAdmitted() {
        listOf("", "·", "4:3", "+ 12 %", "\\n", "\\u00b7", "\$name", "\${a.b} · \${c}", "QorveL").forEach {
            assertAdmitted("Text(\"$it\")")
        }
        assertFound("Bienvenue sur QorveL", """Text("Bienvenue sur QorveL")""")
    }

    @Test
    fun aLiteralThatIsNotShownIsAdmitted() {
        assertAdmitted("""// Text("Bonjour")""")
        assertAdmitted("""/* Text("a") /* nested */ Text("Bonjour") */""")
        assertAdmitted("""val a = "Text(\"Bonjour\")" """)
        assertAdmitted("""Text(name, modifier = Modifier.testTag("name"))""")
        assertAdmitted("""Text(if (code == "fr") a else b)""")
        assertAdmitted("""Text(if ("fr" != code) a else b)""")
        assertAdmitted("""Text(names["fr"])""")
        assertAdmitted("""Text(when { "fr" in codes -> a else -> b })""")
        assertAdmitted("""Text(when { "fr" !in codes -> a else -> b })""")
        assertAdmitted("""Text(when (code) { "fr", "be" -> a else -> b })""")
        assertAdmitted("""Text(name.removePrefix("UK "))""")
        assertAdmitted("""Text(if (name.startsWith("UK")) a else b)""")
        assertAdmitted("""Column { val title = "Sources" }""")
        assertAdmitted("""val quote = '"'; Text(name); val b = "Bonjour" """)
    }

    @Test
    fun aToolNameOrAnExceptionMessageIsAdmitted() {
        assertAdmitted("""animateFloatAsState(target, label = "scale")""")
        assertAdmitted("""updateTransition(state, label = "card")""")
        assertAdmitted("""animateValue<Float, Vector>(target, label = "scale")""")
        assertAdmitted("""transition.createChildTransition(label = "card") { it }""")
        assertAdmitted("""@Deprecated(message = "Use b") val a = 1""")
        assertAdmitted("""throw IllegalStateException(message = "closed")""")
    }

    @Test
    fun aLambdaGivenAsALabelIsReadByItsOwnCalls() {
        assertFound("Nom", """Field(label = { Text("Nom", Modifier.testTag("name")) })""")
    }

    private fun assertFound(text: String, source: String) = assertFound(listOf(text), source)

    /** Exactly these texts, in this order: one message each. */
    private fun assertFound(texts: List<String>, source: String) {
        val violations = check(source)
        assertEquals("$source\n$violations", texts.size, violations.size)
        texts.zip(violations).forEach { (text, violation) -> assertTrue("$text in $violation", violation.contains(text)) }
    }

    private fun assertAdmitted(source: String) = assertEquals(source, emptyList<String>(), check(source))

    private fun check(source: String): List<String> {
        write("main/Case.kt", source)
        return HardcodedText.violations(tmp.root)
    }

    private fun write(path: String, text: String) {
        val file = File(tmp.root, path)
        file.parentFile.mkdirs()
        file.writeText(text)
    }
}
