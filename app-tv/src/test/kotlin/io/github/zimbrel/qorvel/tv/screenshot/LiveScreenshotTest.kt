package io.github.zimbrel.qorvel.tv.screenshot

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.overlay.ChannelVariant
import io.github.zimbrel.qorvel.tv.logo.FakeLogoLoader
import io.github.zimbrel.qorvel.tv.logo.Logo
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.core.graphics.createBitmap
import androidx.media3.common.text.Cue
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.db.ReminderState
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.EffectiveGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.tv.PLAYER_TAG
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.LIST_INSET
import io.github.zimbrel.qorvel.tv.channels.RankedList
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.live.IdleWarning
import io.github.zimbrel.qorvel.tv.live.LiveEngines
import io.github.zimbrel.qorvel.tv.live.LiveScreen
import io.github.zimbrel.qorvel.tv.live.LiveSource
import io.github.zimbrel.qorvel.tv.live.NOTHING_WATCHED
import io.github.zimbrel.qorvel.tv.live.ReplayItem
import io.github.zimbrel.qorvel.tv.live.SAMPLE_CHANNEL
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ON_AIR
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.live.capOf
import io.github.zimbrel.qorvel.tv.live.openLive
import io.github.zimbrel.qorvel.tv.live.sampleQualities
import io.github.zimbrel.qorvel.tv.live.programme
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.SoundFormat
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.TrackSound
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.player.media3.Media3Subtitles
import io.github.zimbrel.qorvel.tv.reminders.DueReminders
import io.github.zimbrel.qorvel.tv.reminders.FakeReminders
import io.github.zimbrel.qorvel.tv.reminders.RemindedScreens
import io.github.zimbrel.qorvel.tv.reminders.reminderOf
import io.github.zimbrel.qorvel.tv.ui.WithinScreenMargin
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import io.github.zimbrel.qorvel.ui.movies.LocalDeviceClock
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowDialog

/** The live screen, its picture aside: Robolectric draws nothing on a surface. */
@OptIn(ExperimentalTestApi::class)
class LiveScreenshotTest : ScreenshotTest() {

    private lateinit var engine: FakePlaybackEngine<Surface>

    /** Never answers, for a channel that loads. */
    private var loads = false

    /** Where the provider of a replay can start it. */
    private var starts = ReplayStarts.ANYWHERE

    @Composable
    private fun Live(
        channel: EffectiveChannel = SAMPLE_CHANNEL,
        onAir: OnAir = SAMPLE_ON_AIR,
        level: RenderLevel = RenderLevel.STANDARD,
        language: String = "fr",
        replay: LiveReplay? = null,
        blocked: RatedProgramme? = null,
        inset: LiveInset? = null,
        margin: Int = 0,
        others: Map<Channel, EffectiveChannel> = emptyMap(),
        variant: Channel? = null,
        hasLogo: Boolean = true,
        logo: ImageBitmap? = LOGO_PICTURE,
        showsNumbers: Boolean = true,
        direction: LayoutDirection = LayoutDirection.Ltr,
        same: List<Channel> = emptyList(),
    ) = InterfaceLanguage(language) {
        AppScreen(margin = margin) {
            CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDeviceClock provides object : Clock { override fun now() = SAMPLE_TIME }) {
                LiveScreen(
                    lists = remember {
                        val groups = if (others.isEmpty()) emptyList() else listOf(EffectiveGroup(ProviderGroup("s", "all"), "All", listOf(ITEM) + others.keys))
                        ChannelLists(mapOf(ITEM to channel) + others, mapOf(ChannelRanking.COUNTRY to RankedList(groups)), isCurrent = true, showsNumbers = showsNumbers)
                    },
                    ranking = ChannelRanking.COUNTRY,
                    wanted = remember { MutableStateFlow(openLive(ITEM).copy(replay = replay, variant = variant)) },
                    source = LiveSource(
                        itemOf = { if (loads) awaitCancellation() else PlaybackItem("http://stream.invalid/1") },
                        onAir = { _, _ -> flowOf(onAir) },
                        clock = object : Clock { override fun now() = SAMPLE_TIME },
                        renderLevel = flowOf(level),
                        engine = { FakePlaybackEngine<Surface>().also { engine = it } },
                        watched = NOTHING_WATCHED,
                        replayOf = { _, _, seen -> ReplayItem(PlaybackItem("http://stream.invalid/replay"), seen, starts) },
                        cap = blocked?.let { capOf(flowOf(it)) },
                        logoUrl = { LOGO.takeIf { hasLogo } },
                        logos = { FakeLogoLoader(logo?.let { mapOf(checkNotNull(Logo.of(LOGO)) to it) }.orEmpty()) },
                        engines = LiveEngines(flowOf(emptyMap())) {},
                        variants = flowOf(if (same.isEmpty()) emptyList() else listOf(ChannelVariant("v", listOf(ITEM) + same))),
                        sourceNames = flowOf(mapOf(ITEM.sourceId to "Lumen", "t" to "Orage Télévision par internet")),
                    ),
                    onList = {},
                    onLeave = {},
                    inset = inset,
                )
            }
        }
    }

    /** OK held over the picture: the qualities of the line, or the banner in full for a line of one. */
    private fun holdOk() {
        compose.onAllNodesWithTag(PLAYER_TAG).onLast().performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        compose.waitForIdle()
    }

    /** OK over the closed banner, the sounds and the subtitles of the stream being known. */
    private fun openBanner() {
        engine.offerTracks(TRACKS)
        compose.onAllNodesWithTag(PLAYER_TAG).onLast().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
    }

    private fun picture() {
        engine.describe(StreamInfo(hasPicture = true, audioChannels = 2))
        engine.offerVideoSize(VideoSize(1920, 1080))
    }

    @Test
    fun aProgrammeAndTheTwoThatFollow() = screenshots("live-banner", ::picture) { level -> Live(level = level) }

    /** A line of three qualities, its second playing. */
    @Test
    fun aLineOfSeveralQualities() = screenshots("live-banner-qualities", ::picture) { level ->
        val qualities = sampleQualities(ITEM)
        Live(qualities, level = level, variant = qualities.variants[1].channel)
    }

    /** Its qualities listed over the picture, the one playing under the remote. */
    @Test
    fun theQualitiesOfALine() = screenshots("live-qualities-panel", then = {
        picture()
        hideBanner()
        holdOk()
    }) { level -> Live(sampleQualities(ITEM), level = level) }

    private val elsewhere = Channel("t", "7")

    /** The same channel of another source after them, with its own quality. */
    @Test
    fun theQualitiesOfALineAndTheOtherSource() = screenshots("live-qualities-sources", then = { picture(); hideBanner(); holdOk() }) { level ->
        Live(sampleQualities(ITEM), level = level, others = mapOf(elsewhere to SAMPLE_CHANNEL.copy(deliveredName = "Hexa HD")), same = listOf(elsewhere))
    }

    @Test
    fun aSwitchToTheOtherSourceInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("live-switched-source-$language", then = { picture(); hideBanner(); engine.end(); compose.waitForIdle() }) {
            Live(language = language, others = mapOf(elsewhere to SAMPLE_CHANNEL), same = listOf(elsewhere))
        }
    }

    /** Opened in full by OK: the texts whole, how to close it. */
    @Test
    fun theBannerOpenedInFull() = screenshots("live-banner-open", then = { picture(); openBanner() }) { level -> Live(level = level) }

    /** Opened over a line of several qualities: the one playing, and the way to their list. */
    @Test
    fun theBannerOpenedInFullOverALineOfSeveralQualities() = screenshots("live-banner-open-qualities", then = { picture(); openBanner() }) { level ->
        val qualities = sampleQualities(ITEM)
        Live(qualities, level = level, variant = qualities.variants[1].channel)
    }

    /** The remote gone from the qualities to the sound. */
    @Test
    fun theSoundUnderTheRemote() = screenshots("live-banner-open-sound", then = { picture(); openBanner(); press(Key.DirectionRight) }) { level -> Live(sampleQualities(ITEM), level = level) }

    /** Its sounds listed over the picture, the one playing under the remote. */
    @Test
    fun theSoundsOfAStream() = screenshots("live-sound-panel", then = { picture(); openBanner(); press(Key.DirectionCenter) }) { level -> Live(level = level) }

    /** The same for its subtitles, which may be turned off. */
    @Test
    fun theSubtitlesOfAStream() = screenshots("live-subtitles-panel", then = { picture(); openBanner(); press(Key.DirectionRight); press(Key.DirectionCenter) }) { level ->
        Live(level = level)
    }

    private fun press(key: Key) {
        compose.onAllNodesWithTag(PLAYER_TAG).onLast().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test
    fun theBannerOpenedInFullOverALineOfSeveralQualitiesTheOtherWayRoundAndInLargerTexts() {
        val qualities = sampleQualities(ITEM)
        screenshot("live-banner-open-qualities-rtl", then = { picture(); openBanner() }) { Live(qualities, direction = LayoutDirection.Rtl) }
        RuntimeEnvironment.setFontScale(2f)
        screenshot("live-banner-open-qualities-large", then = { picture(); openBanner() }) { Live(qualities, language = "de") }
    }

    /** Opened over long texts, in each language: as high as they need. */
    @Test
    fun theBannerOpenedInFullOverLongTexts() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("live-banner-open-long-$language", then = { rich(); openBanner() }) { Live(LONG_CHANNEL, LONG_ON_AIR, language = language) }
    }

    @Test
    fun theBannerOpenedInFullInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("live-banner-open-large", then = { rich(); openBanner() }) { Live(LONG_CHANNEL, LONG_ON_AIR, language = "de") }
    }

    /** A channel without a logo has its name beside the dial. */
    @Test
    fun withoutALogo() = screenshots("live-banner-no-logo", ::picture) { level -> Live(level = level, hasLogo = false) }

    /** For a profile that wants no number: the logo is in the dial, and the name beside it. */
    @Test
    fun withoutTheNumbers() = screenshots("live-banner-no-numbers", ::picture) { level -> Live(level = level, showsNumbers = false) }

    @Test
    fun aWideLogoInTheDial() = screenshot("live-banner-no-numbers-wide", ::picture) { Live(logo = WIDE_LOGO, showsNumbers = false) }

    @Test
    fun aDarkLogoInTheDial() = screenshot("live-banner-no-numbers-dark", ::picture) { Live(logo = DARK_LOGO, showsNumbers = false) }

    @Test
    fun aLightLogoInTheDial() = screenshot("live-banner-no-numbers-white", ::picture) { Live(logo = WHITE_LOGO, showsNumbers = false) }

    /** Nothing in the dial until it is known whether there is one, then the initials without one. */
    @Test
    fun withoutALogoInTheDial() {
        screenshot("live-banner-no-numbers-pending", ::picture) { Live(logo = null, showsNumbers = false) }
        screenshot("live-banner-no-numbers-no-logo", ::picture) { Live(hasLogo = false, showsNumbers = false) }
    }

    /** The name is the title: it is not beside the dial too. */
    @Test
    fun withoutTheNumbersNorAGuide() = screenshot("live-banner-no-numbers-no-guide", ::picture) { Live(onAir = OnAir.NOTHING, showsNumbers = false) }

    @Test
    fun openedInFullWithoutTheNumbers() = screenshot("live-banner-no-numbers-open", then = { picture(); openBanner() }) { Live(sampleQualities(ITEM), showsNumbers = false) }

    @Test
    fun longNamesWithoutTheNumbers() {
        screenshot("live-banner-no-numbers-long", ::rich) { Live(LONG_CHANNEL, LONG_ON_AIR, showsNumbers = false) }
        screenshot("live-banner-no-numbers-rtl", ::rich) { Live(LONG_CHANNEL, LONG_ON_AIR, direction = LayoutDirection.Rtl, showsNumbers = false) }
        RuntimeEnvironment.setFontScale(2f)
        screenshot("live-banner-no-numbers-large", ::rich) { Live(LONG_CHANNEL, LONG_ON_AIR, language = "de", showsNumbers = false) }
    }

    @Test
    fun theQualitiesWithoutTheNumbers() = screenshot("live-qualities-panel-no-numbers", then = {
        picture()
        hideBanner()
        holdOk()
    }) { Live(sampleQualities(ITEM), showsNumbers = false) }

    /** Everything the other way round but the dial, which turns as any dial. */
    @Test
    fun rightToLeft() = screenshot("live-banner-rtl", ::rich) { Live(LONG_CHANNEL, LONG_ON_AIR, direction = LayoutDirection.Rtl) }

    @Test
    fun inLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("live-banner-large", ::rich) { Live(LONG_CHANNEL, LONG_ON_AIR, language = "de") }
    }

    /** A stream of all the signs: 4K, a high dynamic range, 5.1. */
    @Test
    fun aStreamOfAllTheSigns() = screenshots("live-banner-rich-stream", ::rich) { level -> Live(LONG_CHANNEL, LONG_ON_AIR, level = level) }

    private fun rich() {
        engine.describe(StreamInfo(hasPicture = true, audioChannels = 6, hdr = true))
        engine.offerVideoSize(VideoSize(3840, 2160))
    }

    /** The best quality of a line broke off: the next one plays, which is said over the picture. */
    @Test
    fun aSwitchToTheNextQuality() = screenshots("live-quality-switched", then = {
        engine.end()
        compose.waitForIdle()
        picture()
    }) { level -> Live(sampleQualities(ITEM), level = level) }

    @Test
    fun withinTheWidestMargin() = screenshot("margin-live", { subtitle(Cue.Builder().setText(SUBTITLE).build()) }) { Live(margin = 5) }

    @Test
    fun withoutAGuide() = screenshot("live-no-guide", ::picture) { Live(onAir = OnAir.NOTHING) }

    @Test
    fun longNamesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("live-long-$language", ::picture) { Live(LONG_CHANNEL, LONG_ON_AIR, language = language) }
    }

    @Test
    fun aLongNameWithoutAGuide() = screenshot("live-long-no-guide", ::picture) { Live(LONG_CHANNEL, OnAir.NOTHING) }

    /** A third of it was seen, under its bar called back. */
    @Test
    fun aReplay() = screenshots(
        "live-replay",
        then = {
            picture()
            compose.mainClock.advanceTimeBy(15 * 60_000L)
            press(Key.DirectionUp)
        },
    ) { level -> Live(level = level, replay = replayOf("Cuisine à quatre")) }

    private fun ofAReplay(name: String, keys: List<Key> = emptyList(), language: String = "fr", then: () -> Unit = {}) =
        screenshot("live-replay-$name", then = { picture(); keys.forEach(::press); then(); compose.waitForIdle() }) { Live(language = language, replay = replayOf("Cuisine à quatre")) }

    /** The remote on the line, then on its way to a place that is not opened yet. */
    @Test
    fun aReplayMovedIn() {
        ofAReplay("line", listOf(Key.DirectionUp))
        ofAReplay("aimed", listOf(Key.DirectionUp, Key.DirectionRight, Key.DirectionRight))
        ofAReplay("share", listOf(Key.Six))
    }

    @Test
    fun aReplayPaused() = ofAReplay("paused", listOf(Key.DirectionCenter))

    /** No line, and why. */
    @Test
    fun aReplayThatOnlyPlaysWholeInEachLanguage() {
        starts = ReplayStarts.AT_THE_BEGINNING
        TRANSLATED_LANGUAGES.forEach { ofAReplay("whole-$it", language = it) }
    }

    /** Without seconds. */
    @Test
    fun aReplayThatStartsOnAMinute() {
        starts = ReplayStarts.ON_THE_MINUTE
        ofAReplay("minutes", listOf(Key.DirectionUp, Key.Six))
    }

    /** Said over the bar, which leads elsewhere in it. */
    @Test
    fun aPlaceOfAReplayThatIsRefused() = ofAReplay("refused", listOf(Key.DirectionUp)) {
        engine.refusal = PlaybackError.NETWORK
        press(Key.Six)
        compose.mainClock.advanceTimeBy(45_000)
    }

    @Test
    fun theSoundsOfAReplay() = ofAReplay("sounds") {
        engine.offerTracks(TRACKS)
        compose.waitForIdle()
        repeat(2) { press(Key.DirectionRight) }
        press(Key.DirectionCenter)
    }

    @Test
    fun aBlockedReplay() = screenshot("live-replay-blocked") { Live(replay = replayOf("Film noir"), blocked = ABOVE) }

    @Test
    fun aReplayRightToLeft() = screenshot("live-replay-rtl", then = { picture(); press(Key.DirectionUp) }) { Live(replay = replayOf("Cuisine à quatre"), direction = LayoutDirection.Rtl) }

    @Test
    fun aReplayInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("live-replay-large", ::picture) { Live(LONG_CHANNEL, language = "de", replay = replayOf(LONG_ON_AIR.current?.title)) }
    }

    @Test
    fun aReplayWithLongNamesInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("live-replay-long-$language", ::picture) { Live(LONG_CHANNEL, language = language, replay = replayOf(LONG_ON_AIR.current?.title)) }
    }

    private fun replayOf(title: String?) = LiveReplay(ReplaySlot(SAMPLE_TIME - 90.minutes, SAMPLE_TIME - 45.minutes), title)

    /** Text, over the whole picture and above the banner. */
    @Test
    fun aSubtitle() {
        screenshot("live-subtitle", then = { subtitle(Cue.Builder().setText(SUBTITLE).build()); hideBanner() }) { Live() }
        screenshot("live-subtitle-banner", then = { subtitle(Cue.Builder().setText(SUBTITLE).build()) }) { Live() }
    }

    /** As DVB sends them: an image with its place. */
    @Test
    fun aSubtitleThatIsAnImage() {
        val image = createBitmap(360, 48).apply { Canvas(this).drawText("BONSOIR À TOUS", 8f, 36f, Paint().apply { color = Color.YELLOW; textSize = 36f; isAntiAlias = true }) }
        val cue = Cue.Builder().setBitmap(image).setPosition(0.25f).setPositionAnchor(Cue.ANCHOR_TYPE_START).setLine(0.85f, Cue.LINE_TYPE_FRACTION)
            .setLineAnchor(Cue.ANCHOR_TYPE_START).setSize(0.5f).setBitmapHeight(48f / 576).build()
        screenshot("live-subtitle-image", then = { subtitle(cue); hideBanner() }) { Live() }
    }

    private fun subtitle(cue: Cue) {
        picture()
        engine.subtitle(Media3Subtitles(listOf(cue)))
        compose.waitForIdle()
    }

    /** It goes by itself after some seconds of playback. */
    private fun hideBanner() {
        compose.mainClock.advanceTimeBy(6_000)
        compose.waitForIdle()
    }

    private fun typeOver(keys: List<Key>) {
        picture()
        hideBanner()
        // One screen per language, each in its own activity: the last one has the keys.
        keys.forEach { key -> compose.onAllNodesWithTag(PLAYER_TAG).onLast().performKeyInput { pressKey(key) } }
        compose.waitForIdle()
    }

    /** The digits and the channel they lead to, over the picture. */
    @Test
    fun aNumberTyped() = screenshots("live-number", then = { typeOver(listOf(Key.One, Key.Two)) }) { level -> Live(level = level, others = ANOTHER) }

    /** Said where the digits were, over the picture that goes on. */
    @Test
    fun aNumberNoChannelHas() = screenshots("live-number-unknown", then = { typeOver(List(6) { Key.Nine } + Key.DirectionCenter) }) { level -> Live(level = level) }

    @Test
    fun aNumberNoChannelHasInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("live-number-unknown-$language", then = { typeOver(List(6) { Key.Nine } + Key.DirectionCenter) }) { Live(language = language) }
    }

    @Test
    fun paused() = screenshot(
        "live-paused",
        then = {
            picture()
            compose.onNodeWithTag(PLAYER_TAG).performKeyInput { pressKey(Key.MediaPlayPause) }
        },
    ) { Live() }

    @Test
    fun loading() {
        loads = true
        screenshot("live-loading", then = { compose.mainClock.advanceTimeBy(1_100) }) { Live() }
    }

    @Test
    fun failed() = screenshot("live-failed", then = { engine.fail(PlaybackError.LIMIT_REACHED) }) { Live() }

    @Test
    fun failedInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("live-failed-large", then = { engine.fail(PlaybackError.LIMIT_REACHED) }) { Live() }
    }

    /** Media3 cannot read it: OK has libVLC do so. */
    @Test
    fun aFormatThatLibVlcMayRead() = screenshots("live-format", then = { engine.fail(PlaybackError.FORMAT) }) { level -> Live(level = level) }

    @Test
    fun aFormatThatLibVlcMayReadInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("live-format-$language", then = { engine.fail(PlaybackError.FORMAT) }) { Live(language = language) }
    }

    /** The provider answered the stream with a status: it is said, the address never. */
    @Test
    fun refused() = screenshot(
        "live-refused",
        then = {
            engine.refusal = PlaybackError.NETWORK
            engine.refusalStatus = 404
            engine.fail(PlaybackError.NETWORK, httpStatus = 404)
        },
    ) { Live() }

    @Test
    fun radio() = screenshot("live-radio", then = { engine.describe(StreamInfo(hasPicture = false, audioChannels = 2)) }) {
        Live(EffectiveChannel("Radio Classique", 11, CountryTheme("FR", "music"), hasReplay = false, replayDays = null), OnAir.NOTHING)
    }

    @Test
    fun blocked() {
        screenshots("live-blocked") { level -> Live(level = level, blocked = ABOVE) }
        screenshot("live-blocked-unrated") { Live(onAir = OnAir.NOTHING, blocked = ABOVE.copy(age = null, isOnAdultChannel = true)) }
        screenshot("live-blocked-inset") { Live(blocked = ABOVE, inset = LIST_INSET) }
        screenshot("live-blocked-awaited-inset") { Live(onAir = OnAir.NOTHING, blocked = AWAITED, inset = LIST_INSET) }
    }

    @Test
    fun blockedInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("live-blocked-$language") { Live(LONG_CHANNEL, LONG_ON_AIR, language = language, blocked = ABOVE) }
        screenshot("live-blocked-awaited-$language") { Live(LONG_CHANNEL, OnAir.NOTHING, language = language, blocked = AWAITED) }
    }

    @Test
    fun blockedInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("live-blocked-large") { Live(LONG_CHANNEL, LONG_ON_AIR, blocked = ABOVE) }
    }

    /** Over what plays, in its full light. */
    @Composable
    private fun Reminded(vararg due: ShownReminder, channel: EffectiveChannel = SAMPLE_CHANNEL, level: RenderLevel = RenderLevel.STANDARD, language: String = "fr", margin: Int = 0) {
        Live(level = level, margin = margin)
        InterfaceLanguage(language) {
            QorvelTheme { WithinScreenMargin(margin) {
                DueReminders(
                    remember { FakeReminders().also { it.due.value = due.toList() }.source }, object : Clock { override fun now() = SAMPLE_TIME },
                    remember { RemindedScreens().also { it.lists = ChannelLists(mapOf(OTHER to channel), emptyMap(), isCurrent = true, showsNumbers = true) } }, readLists = null, onWatch = {},
                )
            } }
        }
    }

    /** Over what plays, after the delay chosen with nobody at the remote. */
    @Composable
    private fun Warned(level: RenderLevel = RenderLevel.STANDARD, language: String = "fr") {
        Live(level = level, language = language)
        InterfaceLanguage(language) { QorvelTheme { IdleWarning(45.seconds, onKey = {}) } }
    }

    @Test
    fun anIdleWarning() = screenshots("live-idle", ::picture) { level -> Warned(level) }

    @Test
    fun anIdleWarningInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("live-idle-$language", ::picture) { Warned(language = language) } }

    @Test
    fun anIdleWarningInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("live-idle-large", ::picture) { Warned(language = "de") }
    }

    @Test
    fun aReminder() = screenshots("live-reminder", ::picture) { level -> Reminded(reminderOf(OTHER, TIDES), channel = OTHER_CHANNEL, level = level) }

    @Test
    fun aReminderWithinTheWidestMargin() = screenshot("margin-reminder", ::picture) { Reminded(reminderOf(OTHER, TIDES), channel = OTHER_CHANNEL, margin = 5) }

    @Test
    fun aReminderOfWhatIsNoLongerInTheGuide() =
        screenshot("live-reminder-gone", ::picture) { Reminded(reminderOf(OTHER, TIDES, ReminderState.GONE), channel = OTHER_CHANNEL) }

    @Test
    fun aReminderOfWhatMoved() = screenshot("live-reminder-moved", ::picture) {
        Reminded(reminderOf(OTHER, TIDES, ReminderState.MOVED).copy(wantedStart = TIDES.start - 20.minutes), channel = OTHER_CHANNEL)
    }

    /** The longest it gets: another programme took its place. */
    @Test
    fun aLongReminderInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        screenshot("live-reminder-long-$language", ::picture) { Reminded(LONG_REMINDER, channel = LONG_CHANNEL, language = language) }
        ShadowDialog.getShownDialogs().filter { it.isShowing }.forEach { it.dismiss() }
    }

    @Test
    fun aLongReminderInLargerTexts() {
        RuntimeEnvironment.setFontScale(2f)
        screenshot("live-reminder-large", ::picture) { Reminded(LONG_REMINDER, channel = LONG_CHANNEL) }
    }

    @Test
    fun aReminderInTheLargestTexts() {
        RuntimeEnvironment.setFontScale(1.3f)
        screenshot("live-reminder-large-130", ::picture) { Reminded(LONG_REMINDER, channel = LONG_CHANNEL) }
    }

    /** A summary cut at six lines offers the programme sheet, on the line below the others. */
    @Test
    fun aCutSummaryOffersTheSheet() = screenshots("live-banner-open-cut-summary", then = { rich(); openBanner() }) { level -> Live(LONG_CHANNEL, CUT_ON_AIR, level = level) }

    @Test
    fun aCutSummaryWithoutTheNumbers() = screenshot("live-banner-open-cut-summary-no-numbers", then = { rich(); openBanner() }) { Live(LONG_CHANNEL, CUT_ON_AIR, showsNumbers = false) }

    @Test
    fun aCutSummaryOffersTheSheetInLargerTexts() {
        RuntimeEnvironment.setFontScale(1.3f)
        screenshot("live-banner-open-cut-summary-130", then = { rich(); openBanner() }) { Live(LONG_CHANNEL, CUT_ON_AIR, language = "de") }
    }

    private companion object {
        val CUT_ON_AIR = OnAir(
            guideChannel = "grandest.fr",
            programme(from = -11, to = 109, "Les aventures extraordinaires de la famille Vandenbroucke", List(14) { "Une expédition de trois mois à travers l’Islande, entre glaciers et sources chaudes." }.joinToString(" ")),
            emptyList(),
        )
        val TRACKS = listOf(
            PlaybackTrack("a:0", TrackKind.AUDIO, "fr", null, TrackSound(6, SoundFormat.DOLBY_DIGITAL_PLUS_ATMOS)), PlaybackTrack("a:1", TrackKind.AUDIO, "en", null, TrackSound(2, SoundFormat.AAC)),
            PlaybackTrack("a:2", TrackKind.AUDIO, "fr", "Audiodescription", TrackSound(2, SoundFormat.DOLBY_DIGITAL)),
            PlaybackTrack("s:0", TrackKind.SUBTITLE, "fr", null), PlaybackTrack("s:1", TrackKind.SUBTITLE, "nl", null),
        )

        val OTHER = Channel("s", "2")
        val OTHER_CHANNEL = EffectiveChannel("Horizon", 24, CountryTheme("FR", "documentary"), hasReplay = false, replayDays = null)
        val TIDES = ListedProgramme(SAMPLE_TIME - 1.minutes, SAMPLE_TIME + 29.minutes, "Les Grandes Marées")
        val LONG_REMINDER = reminderOf(OTHER, TIDES.copy(title = "Les aventures extraordinaires de la famille Vandenbroucke au pays des volcans endormis"), ReminderState.REPLACED)
            .copy(wantedTitle = "Le journal de la nuit présenté en direct depuis Strasbourg")
        const val SUBTITLE = "Nous étions trois sur le pont.\nPersonne n’a vu la lumière."
        val ITEM = Channel("s", "1")
        const val LOGO = "http://logos.invalid/hexa.png"

        /** A fictitious logo, of straight lines alone: nothing a machine would draw its own way. */
        val LOGO_PICTURE = ImageBitmap(88, 88).also { bitmap ->
            val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
            canvas.drawRect(Rect(0f, 0f, 88f, 88f), androidx.compose.ui.graphics.Paint().apply { color = androidx.compose.ui.graphics.Color(0xFFE5484D) })
            canvas.drawRect(Rect(22f, 22f, 66f, 66f), androidx.compose.ui.graphics.Paint().apply { color = androidx.compose.ui.graphics.Color.White })
            canvas.drawRect(Rect(32f, 32f, 56f, 56f), androidx.compose.ui.graphics.Paint().apply { color = androidx.compose.ui.graphics.Color(0xFFE5484D) })
        }

        /** Four letters across, as most of them: a quarter as high as wide. */
        val WIDE_LOGO = letters(width = 88, height = 22, color = 0xFFF2C14E)
        val DARK_LOGO = letters(width = 88, height = 66, color = 0xFF14213D)
        val WHITE_LOGO = letters(width = 88, height = 66, color = 0xFFFFFFFF)

        private fun letters(width: Int, height: Int, color: Long) = ImageBitmap(width, height).also { bitmap ->
            val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
            val paint = androidx.compose.ui.graphics.Paint().apply { this.color = androidx.compose.ui.graphics.Color(color) }
            repeat(4) { at -> canvas.drawRect(Rect(at * width / 4f, 0f, (at + 0.7f) * width / 4f, height.toFloat()), paint) }
        }

        /** Number 12, for a number typed over the channel playing. */
        val ANOTHER = mapOf(Channel("s", "2") to EffectiveChannel("Canal Meuse", 12, CountryTheme("BE", null), hasReplay = false, replayDays = null, isProviderNumber = true))
        val AWAITED = RatedProgramme(start = null, age = null, isOnAdultChannel = false, isAwaited = true)
        val ABOVE = RatedProgramme(SAMPLE_TIME - 11.minutes, age = 16, isOnAdultChannel = false)
        val LONG_CHANNEL = EffectiveChannel(
            "France Télévisions Grand Est Alsace Champagne-Ardenne Lorraine HD", 1234, CountryTheme("FR", "documentary"), hasReplay = true, replayDays = 14,
        )
        val LONG_ON_AIR = OnAir(
            guideChannel = "grandest.fr",
            programme(
                from = -11, to = 109, "Les aventures extraordinaires de la famille Vandenbroucke au pays des volcans endormis",
                "Une expédition de trois mois à travers l’Islande, entre glaciers, sources chaudes et villages de pêcheurs, filmée sans équipe ni confort.",
            ),
            listOf(
                programme(from = 109, to = 139, "Le journal de la nuit présenté en direct depuis Strasbourg"),
                programme(from = 139, to = 199, "Rediffusion : Les grandes traversées"),
            ),
        )
    }
}
