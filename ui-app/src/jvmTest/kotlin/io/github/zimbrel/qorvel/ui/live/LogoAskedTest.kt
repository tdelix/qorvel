package io.github.zimbrel.qorvel.ui.live

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChannelCorrections
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_logo_invalid
import io.github.zimbrel.qorvel.resources.ask_logo_original
import io.github.zimbrel.qorvel.resources.ask_save
import io.github.zimbrel.qorvel.resources.menu_change_logo
import io.github.zimbrel.qorvel.resources.organize_logo_changed
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.vault.Hands
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.rules.TestRule

/** The address of a logo, asked for over the list. Fictive values only. */
@OptIn(ExperimentalComposeUiApi::class)
class LogoAskedTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val loop = SceneLoop()
    private val scope = CoroutineScope(SupervisorJob() + loop)
    private val alpha = LiveChannel(Channel("s", "1"), "Alpha")
    private val change = OrganizeGesture.ChangeLogo(alpha.channel)
    private val written = mutableListOf<OrganizeGesture<Channel>>()
    private var given: ChannelCorrections? = null
    private val editing = ListEditing(flowOf(emptyList()), ListEdits(scope) { written += it; CompletableDeferred(GestureEnd.Done) }, correctionsOf = { given })
    private val scene by lazy {
        ImageComposeScene(400, 700, density = Density(1f), coroutineContext = loop) {
            UiAppTheme {
                NameAsked(editing, listOf(LiveGroup("g", "Group", listOf(alpha))))
                EditTold(editing.edits)
            }
        }
    }
    private val hands = Hands(loop) { scene }

    @AfterTest
    fun stop() {
        scene.close()
        scope.cancel()
    }

    private fun Hands.typed() = nodes().firstNotNullOf { it.config.getOrNull(SemanticsProperties.EditableText) }.text

    private fun ask() {
        editing.edits.make(change, Named(channel = "Alpha"))
        hands.until(Res.string.menu_change_logo)
        hands.frames(10)
    }

    @Test
    fun anAddressIsKeptWholeOrRefusedWithAWord() = hands.run {
        ask()
        assertEquals("", typed(), "that of the provider may hold credentials")
        assertFalse(shows(Res.string.ask_logo_original))
        for (wrong in listOf("", "not an address", "https://pictures.example.invalid", "file:///sdcard/logo.png")) {
            fill(wrong)
            assertFalse(shows(Res.string.ask_logo_invalid), "told until it changes")
            touch(Res.string.ask_save)
            until(Res.string.ask_logo_invalid)
        }
        assertEquals(emptyList(), written.toList())
        fill("  pictures.example.invalid/alpha.png ")
        touch(Res.string.ask_save)
        assertEquals(listOf<OrganizeGesture<Channel>>(Given(change, "http://pictures.example.invalid/alpha.png")), written.toList())
        until(Res.string.organize_logo_changed, "\u2068Alpha\u2069")
    }

    @Test
    fun theOneGivenBeforeIsThereAndGivesWayToThatOfTheProvider() = hands.run {
        given = ChannelCorrections(name = null, logoUrl = "https://pictures.example.invalid/before.png", country = null, theme = null, guide = null, deliveredName = null, deliveredLogoUrl = null)
        ask()
        assertEquals("https://pictures.example.invalid/before.png", typed())
        touch(Res.string.ask_save)
        assertEquals(emptyList(), written.toList(), "it is as it was")
        ask()
        touch(Res.string.ask_logo_original)
        assertEquals(listOf<OrganizeGesture<Channel>>(Given(change, null)), written.toList())
    }
}
