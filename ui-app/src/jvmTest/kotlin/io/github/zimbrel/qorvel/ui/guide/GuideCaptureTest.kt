package io.github.zimbrel.qorvel.ui.guide

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.ui.capture
import io.github.zimbrel.qorvel.ui.live.ListEdits
import io.github.zimbrel.qorvel.ui.live.LiveSession
import io.github.zimbrel.qorvel.ui.live.MainEntry
import io.github.zimbrel.qorvel.ui.live.MainFrame
import java.util.Locale
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

/** The guide in the frame of the app, in French, at the widths of a phone and of tablets, held upright and sideways. */
class GuideCaptureTest {
    private val language = Locale.getDefault()
    private val zone = TimeZone.getDefault()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engine = FakePlaybackEngine<Any>()
    private val sample = SampleGuide()
    private val session = LiveSession(scope, engine, MutableStateFlow(listOf(sample.channel(1))), sample.channel(1)) { PlaybackItem("http://stream.invalid/live") }

    @BeforeTest
    fun inFrance() {
        Locale.setDefault(Locale.FRANCE)
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Brussels"))
    }

    @AfterTest
    fun stop() {
        session.close()
        scope.cancel()
        Locale.setDefault(language)
        TimeZone.setDefault(zone)
    }

    private fun shown(
        name: String, width: Int, height: Int, held: HeldGuide = inFrenchGroup(), source: GuideSource = sample.source(),
        fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, plays: Boolean = true, session: LiveSession<Channel> = this.session,
    ) {
        if (plays) session.start()
        runBlocking { delay(300) }
        val playing = GuidePlaying(session, { m -> Box(m.background(Color(0xFF1B2F4B))) }, {}).takeIf { plays }
        capture(name, width, height, fontScale, direction) {
            MainFrame(MainEntry.GUIDE, {}, entries = listOf(MainEntry.TV, MainEntry.GUIDE, MainEntry.SETTINGS)) {
                GuideScreen(source, held, ListGrouping.COUNTRY, playing, { _, _ -> }, { _, _, _ -> }, gaps = {}, edits = ListEdits(scope) { CompletableDeferred(GestureEnd.Done) })
            }
        }
    }

    private fun inFrenchGroup() = HeldGuide().also { it.show(Country("FR").encode()) }

    private fun held(panel: GuidePanel) = HeldGuide().also { it.panel = panel }

    /** What a finger on the programme the first channel shows does. */
    private fun chosen(isDescribedBeside: Boolean) = HeldGuide().also { held ->
        val onAir = onAirOf(sample)
        held.touched(Airing(sample.channel(0), onAir), isDescribedBeside)
    }

    @Test fun upright360() = shown("guide-grid-360", 360, 740)

    /** Another quality of the line of the second channel, which leads it no more, plays: the same as when it does. */
    @Test fun anotherQualityPlays() {
        val other = Channel("s", "99999")
        val source = { SampleGuide(qualityOfTheSecond = other).source() }
        fun its() = LiveSession(scope, FakePlaybackEngine<Any>(), MutableStateFlow(listOf(other)), other) { PlaybackItem("http://stream.invalid/live") }
        shown("guide-grid-360", 360, 740, source = source(), session = its())
        shown("guide-grid-960x600", 960, 600, source = source(), session = its())
    }

    @Test fun sideways740() = shown("guide-grid-740x360", 740, 360)

    @Test fun upright600() = shown("guide-grid-600", 600, 960)

    @Test fun sideways960() = shown("guide-grid-960x600", 960, 600)

    @Test fun upright840() = shown("guide-grid-840", 840, 1200)

    @Test fun firstGroup360() = shown("guide-grid-first-group-360", 360, 740, HeldGuide())

    @Test fun largeText960() = shown("guide-grid-960x600-text130", 960, 600, fontScale = 1.3f)

    @Test fun nothingPlays360() = shown("guide-grid-idle-360", 360, 740, plays = false)

    @Test fun chosenBeside960() = shown("guide-grid-chosen-960x600", 960, 600, chosen(isDescribedBeside = true))

    @Test fun anotherDay360() = shown("guide-grid-evening-360", 360, 740, HeldGuide().also { it.goTo(sample.now + 25.hours) })

    @Test fun sheet360() = shown("guide-grid-sheet-360", 360, 740, chosen(isDescribedBeside = false))

    @Test fun sheetSideways740() = shown("guide-grid-sheet-740x360", 740, 360, chosen(isDescribedBeside = false))

    @Test fun groups360() = shown("guide-grid-groups-360", 360, 740, held(GuidePanel.GROUPS))

    /** With the channels watched last after the favourites. */
    @Test fun recentAmongTheGroups360() = shown("guide-grid-groups-recent-360", 360, 740, held(GuidePanel.GROUPS), SampleGuide(recent = listOf(5, 1, 3)).source())

    @Test fun recent360() = shown("guide-grid-recent-360", 360, 740, HeldGuide().also { it.show(OrderContainer.Recent.encode()) }, SampleGuide(recent = listOf(5, 1, 3)).source())

    private fun chosenRecent(isDescribedBeside: Boolean) = HeldGuide().also { held ->
        held.show(OrderContainer.Recent.encode())
        held.touched(Airing(sample.channel(0), onAirOf(sample)), isDescribedBeside)
    }

    @Test fun recentSheet360() = shown("guide-grid-recent-sheet-360", 360, 740, chosenRecent(isDescribedBeside = false), SampleGuide(recent = listOf(5, 0, 3)).source())

    @Test fun recentSheetInTextsTwiceAsLarge() = shown("guide-grid-recent-sheet-360-text200", 360, 740, chosenRecent(isDescribedBeside = false), SampleGuide(recent = listOf(5, 0, 3)).source(), fontScale = 2f)

    @Test fun recentBeside960() = shown("guide-grid-recent-chosen-960x600", 960, 600, chosenRecent(isDescribedBeside = true), SampleGuide(recent = listOf(5, 0, 3)).source())

    @Test fun days360() = shown("guide-grid-days-360", 360, 740, held(GuidePanel.DAYS))

    @Test fun daysInTextsTwiceAsLarge() = shown("guide-grid-days-360-text200", 360, 740, held(GuidePanel.DAYS), fontScale = 2f)

    /** The command has the colour of the line of the time, which goes through it here. */
    @Test fun noGuideEarlier360() = shown("guide-grid-no-guide-earlier-360", 360, 740, HeldGuide().also { it.goTo(sample.now - 70.minutes) }, sample.source(hasGuide = false))

    /** Of a past nothing was sent for, among them some that have no guide at all. */
    @Test fun nothingSixDaysAgo360() = shown("guide-grid-nothing-then-360", 360, 740, inFrenchGroup().also { it.goTo(sample.now - 6.days) })

    @Test fun nothingSixDaysAgoInTextsTwiceAsLarge() = shown("guide-grid-nothing-then-360-text200", 360, 740, inFrenchGroup().also { it.goTo(sample.now - 6.days) }, fontScale = 2f)

    @Test fun noGuide360() = shown("guide-grid-no-guide-360", 360, 740, source = sample.source(hasGuide = false))

    @Test fun failure360() { engine.refusal = PlaybackError.FORMAT; shown("guide-grid-failure-360", 360, 740) }

    @Test fun largeText360() = shown("guide-grid-360-text130", 360, 740, fontScale = 1.3f)

    @Test fun sideways1280() = shown("guide-grid-1280x800", 1280, 800)

    /** The sixth channel has no name: its number stands for it. */
    @Test fun longNumber360() = shown("guide-grid-number-360", 360, 740, source = SampleGuide(firstNumber = 12_340).source())

    @Test fun largestText360() = shown("guide-grid-360-text200", 360, 740, fontScale = 2f)

    @Test fun rightToLeft360() = shown("guide-grid-360-rtl", 360, 740, direction = LayoutDirection.Rtl)

    private companion object {
        fun onAirOf(sample: SampleGuide) = runBlocking {
            val window = io.github.zimbrel.qorvel.core.db.GuideWindow(listOf(sample.channel(0)), sample.now, sample.now + 1.hours)
            var found: io.github.zimbrel.qorvel.core.db.GuideRows? = null
            sample.source().windows(kotlinx.coroutines.flow.flowOf(window)).collect { found = it }
            found!!.rows.single().first { it.start <= sample.now && it.stop > sample.now }
        }
    }
}
