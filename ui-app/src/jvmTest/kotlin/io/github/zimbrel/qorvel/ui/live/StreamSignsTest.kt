package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_replay_days
import io.github.zimbrel.qorvel.tv.live.Definition
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.OnMainThread
import io.github.zimbrel.qorvel.ui.SceneLoop
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.comes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.junit.Rule
import org.junit.rules.TestRule

/** What is said of the stream that plays, and the room it takes beside the name of the channel: none of the height of the banner. */
@OptIn(ExperimentalComposeUiApi::class)
class StreamSignsTest {
    @get:Rule
    val main: TestRule = OnMainThread()

    private val replay by lazy { runBlocking { getString(Res.string.live_replay_days, 7) } }
    private val line = LiveChannel(Channel("s", "1"), "Hexa", hasReplay = true, replayDays = 7)

    @Test
    fun whatIsNotKnownIsNotSaid() {
        assertEquals(StreamFacts(), streamFacts(null, null, null))
        assertEquals(StreamFacts(), streamFacts(StreamInfo(hasPicture = true, audioChannels = null), null, line.copy(hasReplay = false)))
        assertEquals(StreamFacts(hasReplay = true), streamFacts(null, null, line.copy(replayDays = null)))
        assertEquals(StreamFacts(hasReplay = true), streamFacts(null, null, line.copy(replayDays = 0)))
        assertEquals(emptyList(), banner(360, StreamFacts(audioChannels = 3)).signs, "a number of channels that has no name")
    }

    @Test
    fun whatWasMeasuredIsSaid() {
        val stream = StreamInfo(hasPicture = true, audioChannels = 6, hdr = true)
        assertEquals(StreamFacts(Definition.UHD, isHdr = true, audioChannels = 6, hasReplay = true, replayDays = 7), streamFacts(stream, VideoSize(3840, 2160), line))
        assertEquals(StreamFacts(isSoundAlone = true, audioChannels = 2), streamFacts(StreamInfo(hasPicture = false, audioChannels = 2), VideoSize(1920, 1080), null), "no picture is measured")
        assertEquals(listOf("4K", "HDR", "5.1", replay), banner(560, ALL).signs)
    }

    @Test
    fun theBannerIsAsHighWithThemAsWithout() {
        for (width in listOf(140, 220, 360, 560, 900)) for (fontScale in listOf(0.85f, 1f, 1.3f, 2f)) for (hasLogo in listOf(null, false, true)) {
            val where = "$width dp, texts at $fontScale, logo $hasLogo"
            assertEquals(banner(width, StreamFacts(), fontScale, hasLogo).height, banner(width, ALL, fontScale, hasLogo).height, where)
        }
    }

    @Test
    fun theNameIsNeverCutForThem() {
        for (width in listOf(140, 220, 360, 560)) assertEquals(banner(width, StreamFacts()).nameWidth, banner(width, ALL).nameWidth, "$width dp")
        val few = banner(220, ALL).signs
        assertTrue(few.size in 1..3, "those there is room for, the first ones first: $few")
        assertEquals(listOf("4K", "HDR", "5.1", replay).take(few.size), few)
    }

    private class Drawn(val height: Int, val nameWidth: Float, val signs: List<String>)

    /** The banner in [width], its name beside a logo that [hasLogo] or not, null where none is ever looked for. */
    private fun banner(width: Int, facts: StreamFacts, fontScale: Float = 1f, hasLogo: Boolean? = null): Drawn {
        val loop = SceneLoop()
        var height = 0
        val logo: (@Composable () -> Boolean)? = hasLogo?.let { isShown -> { if (isShown) Box(Modifier.size(40.dp, 27.dp)); isShown } }
        val scene = ImageComposeScene(1000, 400, density = Density(1f), coroutineContext = loop) {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                UiAppTheme { Box(Modifier.width(width.dp).onSizeChanged { height = it.height }) { WhatPlays(NAME, logo, LiveAbout(stream = facts), size = 16, Modifier.fillMaxWidth()) } }
            }
        }
        try {
            var nanos = 0L
            fun frame() { loop.run(); nanos += 16_000_000; scene.render(nanos).close(); loop.run(); Thread.sleep(2) }
            fun texts() = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                .mapNotNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.let { it.text to node } }
            repeat(4) { frame() }
            // The words are read apart from the first frames.
            assertTrue(comes({ frame() }) { texts().none { it.first.isEmpty() } }, "a word never came")
            repeat(2) { frame() }
            val placed = texts().filter { it.second.layoutInfo.isPlaced }
            return Drawn(height, placed.firstOrNull { it.first == NAME }?.second?.boundsInRoot?.width ?: 0f, placed.map { it.first } - NAME)
        } finally {
            scene.close()
        }
    }

    private companion object {
        const val NAME = "Azur Grand"
        val ALL = StreamFacts(Definition.UHD, isHdr = true, audioChannels = 6, hasReplay = true, replayDays = 7)
    }
}
