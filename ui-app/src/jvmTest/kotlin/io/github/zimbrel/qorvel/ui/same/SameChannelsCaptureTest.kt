package io.github.zimbrel.qorvel.ui.same

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.live.StreamServer
import io.github.zimbrel.qorvel.tv.organize.SameChannel
import io.github.zimbrel.qorvel.tv.organize.SameList
import io.github.zimbrel.qorvel.tv.organize.SameMember
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.LocalViewerLocale
import io.github.zimbrel.qorvel.ui.capture
import io.github.zimbrel.qorvel.ui.live.ItemMenu
import io.github.zimbrel.qorvel.ui.live.ItemMenuPanel
import io.github.zimbrel.qorvel.ui.live.LiveScreen
import io.github.zimbrel.qorvel.ui.live.LiveSession
import io.github.zimbrel.qorvel.ui.live.LiveStandIns
import io.github.zimbrel.qorvel.ui.live.actions
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** The channels several sources have in common, on a phone, with large texts and on a computer. Fictive names only. */
class SameChannelsCaptureTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun stop() = scope.cancel()

    private fun member(source: String, name: String?, isAccepted: Boolean = false) = Channel(source, "$name").let { SameMember(it, source, it.takeIf { name != null }, name, isAccepted) }

    private val aurore = SameChannel(listOf(member("Salon", "Canal Aurore HD"), member("Voyage", "Canal Aurore")), variant = null)
    private val stadium = SameChannel(listOf(member("Salon", "Stade Bleu"), member("Voyage", "Stade Bleu FHD"), member("Grand-mère", "Stade Bleu")), variant = null, isByGuide = true)
    private val nord = SameChannel(listOf(member("Salon", "Nordlicht", true), member("Voyage", null, true)), "n")
    private val phare = SameChannel(listOf(member("Salon", "Radio Phare", true), member("Voyage", "Radio Phare", true), member("Grand-mère", "Phare", true)), "p")
    private val all = SameList(listOf(aurore, stadium, nord, phare))

    private fun said(name: String, width: Int = 360, height: Int = 640, fontScale: Float = 1f, language: String = "fr", content: @Composable () -> Unit) {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(language))
        try {
            capture(name, width, height, fontScale) { CompositionLocalProvider(LocalViewerLocale provides Locale.forLanguageTag(language), content) }
        } finally {
            Locale.setDefault(before)
        }
    }

    private fun list(name: String, same: SameList = all, width: Int = 360, fontScale: Float = 1f, language: String = "fr") =
        said(name, width, if (fontScale > 1f) 900 else 640, fontScale, language) { SameChannelsList(same, {}, {}) }

    @Test fun theList() = list("same-list-360-fr")

    @Test fun theListAt130PercentText() = list("same-list-360-de-text130", fontScale = 1.3f, language = "de")

    @Test fun theListOnAComputer() = list("same-list-1024-fr", width = 1024)

    @Test fun nothingInCommon() = list("same-none-360", SameList(emptyList()), language = "en")

    @Test fun whileTheyAreLookedFor() = list("same-searching-360", SameList(listOf(phare), isSearching = true), language = "en")

    private fun sheet(name: String, same: SameChannel, width: Int = 360, fontScale: Float = 1f, language: String = "fr") = said(name, width, 560, fontScale, language) { SameSheet(same, {}, {}) }

    @Test fun oneToConfirmAt130PercentText() = sheet("same-ask-360-fr-text130", aurore, fontScale = 1.3f)

    @Test fun oneToConfirmOnAComputer() = sheet("same-ask-1024-fr", aurore, width = 1024)

    @Test fun oneToSeparate() = sheet("same-separate-360-fr", nord)

    @Test fun oneOfThreeToSeparateAt130PercentText() = sheet("same-separate-three-360-de-text130", phare, fontScale = 1.3f, language = "de")

    @Test
    fun theMenuOfAChannel() {
        val line = LiveChannel(aurore.members.first().channel, "Canal Aurore HD")
        val group = LiveGroup(Country("FR").encode(), null, listOf(line))
        val menu = ItemMenu(group, line)
        said("same-menu-360-fr-text130", height = 700, fontScale = 1.3f) { ItemMenuPanel(menu, menu.actions(listOf(group), ListGrouping.COUNTRY, emptySet(), same = all), {}) }
    }

    /** The live of the other source, just after it took the place of the one asked for. */
    private fun switched(name: String, width: Int, height: Int, fontScale: Float = 1f) {
        val engine = FakePlaybackEngine<Any>()
        val session = LiveSession(scope, engine, MutableStateFlow(listOf("Canal Aurore")), "Canal Aurore", standIns = LiveStandIns({ listOf("other") }, { it }, { StreamServer(it) })) { PlaybackItem("http://stream.invalid/$it") }
        session.start()
        runBlocking {
            withTimeout(5_000) { session.playback.first { it == LivePlayback.Playing } }
            engine.fail(PlaybackError.NETWORK)
            withTimeout(5_000) { session.switched.first { it != null }; session.playback.first { it == LivePlayback.Playing } }
        }
        said(name, width, height, fontScale) { LiveScreen(session, listOf("Canal Aurore"), { it }, { m -> Box(m.background(Color(0xFF1B2F4B))) }, source = { "Voyage" }) }
        session.close()
    }

    @Test fun anotherSourceTookOverAt130PercentText() = switched("same-switched-360-fr-text130", 360, 640, 1.3f)

    @Test fun anotherSourceTookOverOnAComputer() = switched("same-switched-1024-fr", 1024, 640)
}
