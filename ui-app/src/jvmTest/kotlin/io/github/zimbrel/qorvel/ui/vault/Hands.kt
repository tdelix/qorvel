package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.comes
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

/** Whoever is in front of [scene], which [loop] runs: reads what it says, touches it and types. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
internal class Hands(private val loop: SceneLoop, private val scene: () -> ImageComposeScene) {
    private var nanos = 0L

    /** Each picture is closed: as it is not of the memory of Java, those of a wait that fails would fill the computer before they are collected. */
    fun frames(count: Int = 6) = repeat(count) { loop.run(); nanos += 16_000_000; scene().render(nanos).close(); loop.run(); Thread.sleep(2) }

    fun nodes() = scene().semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }

    fun SemanticsNode.says() = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString { it.text }

    fun said(what: StringResource, vararg with: Any) = runBlocking { getString(what, *with) }

    fun shows(text: String) = nodes().any { text in it.says() }

    fun shows(what: StringResource, vararg with: Any) = shows(said(what, *with))

    fun until(text: String) {
        if (!comes({ frames(1) }) { shows(text) }) error("never: $text, but ${nodes().map { it.says() }}")
        frames()
    }

    fun until(what: StringResource, vararg with: Any) = until(said(what, *with))

    fun touch(text: String) {
        val node = nodes().firstOrNull { it.says() == text && SemanticsActions.OnClick in it.config } ?: error("no $text in ${nodes().map { it.says() }}")
        assertTrue(node.boundsInRoot.height >= 48f && node.boundsInRoot.width >= 48f, "$text is too small for a finger")
        checkNotNull(node.config[SemanticsActions.OnClick].action)()
        frames()
    }

    fun touch(what: StringResource, vararg with: Any) = touch(said(what, *with))

    /** On the letters of the screen, until [word] is there to choose. */
    fun type(word: String) {
        for (letter in word) {
            if (nodes().any { it.says() == word && SemanticsActions.OnClick in it.config }) break
            touch(letter.uppercase())
        }
        touch(word)
    }

    /** In the only field there is. */
    fun fill(text: String) {
        checkNotNull(nodes().single { SemanticsActions.SetText in it.config }.config[SemanticsActions.SetText].action)(AnnotatedString(text))
        frames()
    }

    fun press(key: Key, character: Char? = null) {
        scene().sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown, codePoint = character?.code ?: 0))
        scene().sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp, codePoint = character?.code ?: 0))
        frames(3)
    }
}
