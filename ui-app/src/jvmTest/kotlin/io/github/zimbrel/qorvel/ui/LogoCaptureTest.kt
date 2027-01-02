package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import io.github.zimbrel.qorvel.core.db.FoundProgramme
import io.github.zimbrel.qorvel.core.db.FoundProgrammes
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.guide.GuideScreen
import io.github.zimbrel.qorvel.ui.guide.HeldGuide
import io.github.zimbrel.qorvel.ui.guide.SampleGuide
import io.github.zimbrel.qorvel.ui.live.ChannelListScreen
import io.github.zimbrel.qorvel.ui.live.ChannelListSource
import io.github.zimbrel.qorvel.ui.live.ChannelListState
import io.github.zimbrel.qorvel.ui.live.noProgrammes
import io.github.zimbrel.qorvel.ui.live.HeldChannelList
import io.github.zimbrel.qorvel.ui.live.LiveAbout
import io.github.zimbrel.qorvel.ui.live.LiveScreen
import io.github.zimbrel.qorvel.ui.live.LiveSession
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.WITHOUT_TITLES
import io.github.zimbrel.qorvel.ui.live.MainFrame
import io.github.zimbrel.qorvel.ui.search.HeldSearch
import io.github.zimbrel.qorvel.ui.search.SearchScreen
import io.github.zimbrel.qorvel.ui.search.SearchSource
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

/**
 * The logos in the screens: a wide one, a tall one, one on white, a dark one without a ground, one its server does not have, then the channels
 * that have none. All of them are made up.
 */
class LogoCaptureTest {
    private val language = Locale.getDefault()
    private val zone = TimeZone.getDefault()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sample = SampleGuide()

    private val loader = object : LogoLoader {
        override fun cached(logo: Logo, px: Int): ImageBitmap? = null

        override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? {
            beforeAsking()
            return when (logo.address.substringAfterLast('/')) {
                WIDE -> drawn(px, 1f, 0.3f, ground = Color(0xFF0B5FFF), sign = Color.White)
                TALL -> drawn(px, 0.35f, 1f, ground = Color(0xFFD7263D), sign = Color(0xFFFFE66D))
                LIGHT -> drawn(px, 1f, 1f, ground = Color.White, sign = Color(0xFFE8E8E8))
                DARK -> drawn(px, 1f, 0.6f, ground = null, sign = Color(0xFF15151C))
                else -> null
            }
        }
    }

    private val logos = ChannelLogos({ channel -> LOGOS.getOrNull(channel.key.toInt())?.let { "http://logos.invalid/$it" } }, { loader })

    @BeforeTest
    fun inFrance() {
        Locale.setDefault(Locale.FRANCE)
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Brussels"))
    }

    @AfterTest
    fun stop() {
        scope.cancel()
        Locale.setDefault(language)
        TimeZone.setDefault(zone)
    }

    /** Fitted in a square of [px] pixels as a loader gives it, [width] and [height] being shares of its side. */
    private fun drawn(px: Int, width: Float, height: Float, ground: Color?, sign: Color): ImageBitmap {
        val w = px * width
        val h = px * height
        return ImageBitmap(w.roundToInt(), h.roundToInt()).also { image ->
            val canvas = Canvas(image)
            ground?.let { canvas.drawRect(Rect(0f, 0f, w, h), Paint().apply { color = it }) }
            val paint = Paint().apply { color = sign }
            val radius = minOf(w, h) * 0.3f
            canvas.drawCircle(Offset(w / 2, h / 2), radius, paint)
            canvas.drawRect(Rect(w / 2 - radius, h / 2, w / 2 + radius, h / 2 + radius), paint)
        }
    }

    private fun shown(name: String, width: Int, height: Int, fontScale: Float = 1f, content: @Composable () -> Unit) =
        capture(name, width, height, fontScale) { CompositionLocalProvider(LocalChannelLogos provides logos, content = content) }

    @Test
    fun list360() {
        val channels = SampleGuide.NAMES.mapIndexed { index, name -> LiveChannel(sample.channel(index), name.ifBlank { "${index + 1}" }, index + 1) }
        val source = ChannelListSource(
            groups = { flowOf(listOf(LiveGroup("g", "France", channels))) }, now = { flowOf("Le journal") }, programmes = noProgrammes, clock = sample.clock,
        )
        shown("logos-list-360-text130", 360, 740, fontScale = 1.3f) {
            ChannelListScreen(source, sample.channel(0), {}, { _, _ -> }, null, held = HeldChannelList(ChannelListState(open = "g")))
        }
    }

    private fun guide(name: String, width: Int, height: Int) = shown(name, width, height) {
        MainFrame(MainEntry.GUIDE, {}, entries = listOf(MainEntry.TV, MainEntry.GUIDE, MainEntry.SETTINGS)) {
            GuideScreen(
                sample.source(), HeldGuide().also { it.show(Country("FR").encode()) }, ListGrouping.COUNTRY, null, { _, _ -> }, { _, _, _ -> }, gaps = {},
            )
        }
    }

    @Test fun guide360() = guide("logos-guide-360", 360, 740)

    @Test fun guide960() = guide("logos-guide-960x600", 960, 600)

    @Test
    fun search360() {
        val held = HeldSearch().also { it.text.setTextAndPlaceCursorAtEnd("chasse") }
        val onAir = listOf(0, 1, 2, 3, 4, 6).map { FoundProgramme(listOf(sample.channel(it)), sample.now - 20.minutes, sample.now + 70.minutes, "Chasseurs de tempêtes") }
        shown("logos-search-360", 360, 740) {
            MainFrame(MainEntry.SEARCH, {}, entries = WITHOUT_TITLES) {
                SearchScreen(SearchSource(sample.source(), programmes = { _, _ -> FoundProgrammes(onAir, emptyList(), emptyList()) }), held, { _, _ -> }, { _, _, _ -> })
            }
        }
    }

    /** Four of them side by side, each on a phone high enough for the whole banner, and each plays one channel. */
    @Test
    fun playing() {
        val sessions = listOf(0, 1, 4, 6).map { index ->
            val channel = sample.channel(index)
            LiveSession(scope, FakePlaybackEngine<Any>(), MutableStateFlow(listOf(channel)), channel) { PlaybackItem("http://stream.invalid/live") }.also { it.start() }
        }
        runBlocking { delay(300) }
        shown("logos-playing", 720, 1200) {
            Column {
                sessions.chunked(2).forEach { pair ->
                    Row(Modifier.weight(1f)) { pair.forEach { Playing(it, Modifier.weight(1f)) } }
                }
            }
        }
        sessions.forEach { it.close() }
    }

    @Composable
    private fun Playing(session: LiveSession<Channel>, modifier: Modifier) {
        val name = { channel: Channel -> SampleGuide.NAMES[channel.key.toInt()] }
        LiveScreen(
            session, emptyList(), name, { m -> Box(m.background(Color(0xFF1B2F4B))) }, modifier, WindowSizeClass.of(360f, 640f),
            logo = { playingLogo(it, name(it)) }, about = LiveAbout("Le journal"), list = { Box(it.fillMaxSize()) },
        )
    }

    private companion object {
        const val WIDE = "wide"
        const val TALL = "tall"
        const val LIGHT = "light"
        const val DARK = "dark"
        val LOGOS = listOf(WIDE, TALL, LIGHT, DARK, "gone")
    }
}
