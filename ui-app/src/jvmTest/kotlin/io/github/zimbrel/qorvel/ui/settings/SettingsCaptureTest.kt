package io.github.zimbrel.qorvel.ui.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.overlay.ACCENT
import io.github.zimbrel.qorvel.core.overlay.BACKGROUND
import io.github.zimbrel.qorvel.core.db.SetAsideCopy
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.InterfaceSetting
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.update.UpdateOffer
import io.github.zimbrel.qorvel.tv.crash.CrashReports
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.ui.theme.ACCENTS
import io.github.zimbrel.qorvel.tv.ui.theme.CadranBackground
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.ui.theme.freeAccent
import io.github.zimbrel.qorvel.tv.update.UpdateSearch
import io.github.zimbrel.qorvel.ui.AppPage
import io.github.zimbrel.qorvel.ui.AppRootAt
import io.github.zimbrel.qorvel.ui.DamagedCopies
import io.github.zimbrel.qorvel.ui.LocalViewerLocale
import io.github.zimbrel.qorvel.ui.PlaybackSettings
import io.github.zimbrel.qorvel.ui.TestAppData
import io.github.zimbrel.qorvel.ui.WhoSettings
import io.github.zimbrel.qorvel.ui.capture
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.live.ListEdits
import java.io.StringWriter
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

/** What the settings hold, and the pages that are theirs alone, as a phone, a phone with large texts and a wide window show them. */
class SettingsCaptureTest {
    private var copy: SetAsideCopy? = null
    private val support = TestAppData(damagedCopies = DamagedCopies({ copy }, { true }))
    private val data get() = support.data
    private val scope = CoroutineScope(Dispatchers.Default)
    private val editing = ListEditing(flowOf(emptyList()), ListEdits(scope) { error("nothing is changed here") })
    private val done = CompletableDeferred(SettingEnd.DONE)
    private val crashes by lazy { CrashReportExport(CrashReports(support.folder.resolve("crash")), { _, _ -> done }, { StringWriter() }, { true }) }

    @AfterTest
    fun stop() {
        scope.cancel()
        support.close()
    }

    private fun levels(chosen: RenderSetting) = RenderingSettings(RenderLevel.RICH, flowOf(chosen), { _, _ -> done })

    private val interfaces = InterfaceSettings(MutableStateFlow(InterfaceSetting(chosen = null, automatic = AppInterface.TOUCH)), { _, _ -> done })

    /** All that the phone has. */
    private fun window(
        name: String, width: Int, page: AppPage = AppPage.HOME, height: Int = 640, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, language: String = "en", updates: UpdateSettings = none,
    ) {
        runBlocking {
            data.sources.await().add("Salon", null, SourceSecrets.M3u("http://list.example.invalid/a.m3u"))
            data.sourceManager.kept.first { it?.sources?.size == 1 }
            // Who watches is asked where there are two of them.
            data.viewers.source.create("Tim", null, null).await()
            delay(200)
        }
        val playback = PlaybackSettings(data, hasSmallWindow = true, offersTracks = true)
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(language))
        try {
            capture(name, width, height, fontScale, direction) {
                CompositionLocalProvider(LocalViewerLocale provides Locale.forLanguageTag(language)) {
                    AppRootAt(
                        data, Modifier, page, editing, playback, offersProfiles = true, LANGUAGES, ChannelExport({ done }, { true }), levels(RenderSetting.AUTOMATIC), interfaces,
                        WhoSettings(MutableStateFlow(true), { _, _ -> done }), updates, help = InputHelp.TOUCH, crashes = crashes,
                    )
                }
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    private fun updates(waiting: UpdateOffer?) =
        UpdateSettings(MutableStateFlow(waiting), show = {}, search = { CompletableDeferred(UpdateSearch.UP_TO_DATE) }, takesTestVersions = { true }, takeTestVersions = { _, _ -> done })

    private val none = updates(null)

    /** A version waits for an answer. */
    private val waiting = updates(UpdateOffer(220, "0.0.22", "universal", "https://example.invalid/qorvel.apk", 63_500_000, "a".repeat(64), assetDigest = null))

    @Test fun homeAt360() = window("settings-home-360", 360)

    @Test fun homeInFrench() = window("settings-home-360-fr", 360, language = "fr")

    @Test fun homeInGerman() = window("settings-home-360-de", 360, language = "de")

    @Test fun homeWhileAVersionWaits() = window("settings-home-update-360", 360, updates = waiting)

    @Test fun homeAt130PercentText() = window("settings-home-360-text130", 360, height = 760, fontScale = 1.3f)

    @Test fun homeFromRightToLeft() = window("settings-home-360-rtl", 360, direction = LayoutDirection.Rtl)

    @Test fun homeAt600() = window("settings-home-600", 600, height = 760)

    @Test fun homeAt840() = window("settings-home-840", 840)

    @Test fun homeSideways() = window("settings-home-740x360", 740, height = 360, language = "fr")

    @Test fun homeAt1280() = window("settings-home-1280", 1280, height = 800, language = "fr")

    @Test fun homeAt1280InGerman() = window("settings-home-1280-de", 1280, height = 800, language = "de")

    @Test fun homeOfAComputer() = computer("settings-home-computer-1024", AppPage.APPLICATION)

    @Test fun playbackOfAComputer() = computer("settings-playback-computer-1024", AppPage.PLAYBACK)

    @Test fun levelsOfAComputer() = computer("settings-level-computer-1024", AppPage.LEVEL)

    @Test fun keysOfAComputer() = computer("settings-keys-computer-1024", AppPage.BUTTONS)

    /** All that the computer has: neither a small window, an interface to choose nor updates, and its keys in the place of the gestures. */
    private fun computer(name: String, page: AppPage) {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.FRENCH)
        try {
            val playback = PlaybackSettings(data, hasSmallWindow = false, offersTracks = true)
            capture(name, 1024, 640) {
                CompositionLocalProvider(LocalViewerLocale provides Locale.FRENCH) {
                    AppRootAt(
                        data, Modifier, page, editing, playback, offersProfiles = true, languages = LANGUAGES, export = ChannelExport({ done }, { true }),
                        rendering = RenderingSettings(RenderLevel.STANDARD, flowOf(RenderSetting.AUTOMATIC), { _, _ -> done }, isMeasured = false), who = WhoSettings(MutableStateFlow(true), { _, _ -> done }), help = InputHelp.KEYS, crashes = crashes,
                    )
                }
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun playbackAt360() = window("settings-playback-360", 360, AppPage.PLAYBACK)

    @Test fun playbackInFrench() = window("settings-playback-360-fr", 360, AppPage.PLAYBACK, language = "fr")

    @Test fun playbackInGerman() = window("settings-playback-360-de", 360, AppPage.PLAYBACK, language = "de")

    @Test fun playbackInTextsTwiceAsLarge() = window("settings-playback-360-text200", 360, AppPage.PLAYBACK, height = 900, fontScale = 2f, language = "fr")

    @Test fun playbackSideways() = window("settings-playback-740x360", 740, AppPage.PLAYBACK, height = 360, language = "fr")

    @Test fun organiseInFrench() = window("settings-organise-360-fr", 360, AppPage.ORGANISE, language = "fr")

    @Test fun organiseInGerman() = window("settings-organise-360-de", 360, AppPage.ORGANISE, language = "de")

    @Test fun organiseAt600() = window("settings-organise-600", 600, AppPage.ORGANISE)

    @Test fun channelsInFrench() = window("settings-channels-360-fr", 360, AppPage.CHANNELS, language = "fr")

    @Test fun channelsInGerman() = window("settings-channels-360-de", 360, AppPage.CHANNELS, language = "de")

    @Test fun channelsFromRightToLeft() = window("settings-channels-360-rtl", 360, AppPage.CHANNELS, direction = LayoutDirection.Rtl)

    @Test fun appearanceAt360() = window("settings-appearance-360", 360, AppPage.APPEARANCE)

    @Test fun appearanceInFrench() = window("settings-appearance-360-fr", 360, AppPage.APPEARANCE, language = "fr")

    @Test fun appearanceInGerman() = window("settings-appearance-360-de", 360, AppPage.APPEARANCE, language = "de")

    @Test fun appearanceAt130PercentText() = window("settings-appearance-360-text130", 360, AppPage.APPEARANCE, fontScale = 1.3f)

    @Test fun appearanceAt1280() = window("settings-appearance-1280", 1280, AppPage.APPEARANCE, height = 800, language = "fr")

    @Test fun peopleInFrench() = window("settings-people-360-fr", 360, AppPage.PEOPLE, language = "fr")

    @Test fun peopleInGerman() = window("settings-people-360-de", 360, AppPage.PEOPLE, language = "de")

    @Test fun applicationInFrench() = window("settings-application-360-fr", 360, AppPage.APPLICATION, language = "fr")

    @Test fun applicationInGerman() = window("settings-application-360-de", 360, AppPage.APPLICATION, language = "de")

    @Test fun applicationWithAnUpdateAt360() = window("settings-application-update-360", 360, AppPage.APPLICATION, updates = waiting)

    @Test fun applicationWithAnUpdateAt840() = window("settings-application-update-840", 840, AppPage.APPLICATION, height = 600, updates = waiting)

    @Test fun applicationWithAnUpdateInTextsTwiceAsLarge() = window("settings-application-update-360-text200", 360, AppPage.APPLICATION, height = 1000, fontScale = 2f, updates = waiting)

    @Test fun applicationWithACopy() {
        copy = SetAsideCopy(Instant.parse("2026-12-05T12:00:00Z"), 3_200_000)
        window("settings-application-copy-360", 360, AppPage.APPLICATION, language = "fr")
    }

    @Test fun helpAt360() = window("settings-help-360", 360, AppPage.BUTTONS)

    @Test fun helpInTextsTwiceAsLarge() = window("settings-help-360-text200", 360, AppPage.BUTTONS, height = 1000, fontScale = 2f)

    @Test fun helpOnASmallTablet() = window("settings-help-600", 600, AppPage.BUTTONS, height = 760)

    @Test fun helpBesideItsMenu() = window("settings-help-840", 840, AppPage.BUTTONS, height = 760)

    @Test fun aPageBesideItsMenu() = window("settings-colors-840-text130", 840, AppPage.COLORS, height = 700, fontScale = 1.3f)

    @Test fun idleStopAt360() = window("settings-idle-stop-360", 360, AppPage.IDLE_STOP)

    @Test fun idleStopInFrench() = window("settings-idle-stop-360-fr", 360, AppPage.IDLE_STOP, language = "fr")

    @Test fun startScreenInFrench() = window("settings-start-screen-360-fr", 360, AppPage.START, language = "fr")

    @Test fun startScreenInGermanAt130PercentText() = window("settings-start-screen-360-de-text130", 360, AppPage.START, height = 760, fontScale = 1.3f, language = "de")

    @Test fun startScreenBesideItsMenu() = window("settings-start-screen-1280-fr", 1280, AppPage.START, height = 800, language = "fr")

    @Test fun startScreenInGermanBesideItsMenu() = window("settings-start-screen-1280-de", 1280, AppPage.START, height = 800, language = "de")

    @Test fun interfaceAt360() = window("settings-interface-360", 360, AppPage.INTERFACE, height = 560)

    @Test fun interfaceInTextsTwiceAsLarge() = window("settings-interface-360-text200", 360, AppPage.INTERFACE, height = 1000, fontScale = 2f)

    @Test fun levelAt360() = window("settings-level-360", 360, AppPage.LEVEL)

    @Test fun levelAt130PercentText() = window("settings-level-360-text130", 360, AppPage.LEVEL, height = 760, fontScale = 1.3f)

    @Test fun levelAt1280() = window("settings-level-1280", 1280, AppPage.LEVEL, height = 800)

    @Test fun levelChosen() = capture("settings-level-chosen-360", 360, 640) { LevelPage(levels(RenderSetting.LIGHT), "Kim") {} }

    @Test fun languages() = capture("settings-language-360", 360, 520) { LanguagePage(LANGUAGES, "nl", "Kim", { CompletableDeferred(true) }, {}) }

    @Test fun audioAt360() = window("settings-audio-360", 360, AppPage.AUDIO, height = 760)

    @Test fun audioAt130PercentText() = window("settings-audio-360-text130", 360, AppPage.AUDIO, height = 760, fontScale = 1.3f)

    @Test fun audioAt840() = window("settings-audio-840", 840, AppPage.AUDIO, height = 760)

    @Test fun subtitlesChosen() = capture("settings-subtitles-360", 360, 760) { SubtitlesPage(emptyList(), "Kim", { CompletableDeferred(true) }, {}) }

    @Test fun colors() = capture("settings-colors-360", 360, 760) { ColorsPage(ChosenColors(), "Kim", { CompletableDeferred(true) }, {}) }

    @Test fun colorsChosenAt130PercentText() = capture("settings-colors-chosen-360-text130", 360, 900, 1.3f) {
        ColorsPage(ChosenColors(ACCENTS[4], CadranBackground.INK), "Kim", { CompletableDeferred(true) }, {})
    }

    @Test fun aFreeHue() = capture("settings-colors-hue-360", 360, 760) { ColorsPage(ChosenColors(freeAccent(280)), "Kim", { CompletableDeferred(true) }, {}) }

    @Test fun settingsOfThisDevice() = own("settings-own-360-fr", 360, 1f)

    @Test fun settingsOfThisDeviceAt130PercentText() = own("settings-own-360-fr-text130", 360, 1.3f)

    /** The colours are this device's own, the others are shared. */
    private fun own(name: String, width: Int, fontScale: Float) {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.FRENCH)
        try {
            capture(name, width, 900, fontScale) {
                OwnSettingsPage(mapOf(ACCENT to true, BACKGROUND to true), "Kim", { _, _ -> done }, {})
            }
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun keysAt1280() = keys("settings-keys-1280", 1280, 800)

    @Test fun keysAt360() = keys("settings-keys-360-text130", 360, 1000, 1.3f)

    private fun keys(name: String, width: Int, height: Int, fontScale: Float = 1f) = capture(name, width, height, fontScale) { AppRootAt(data, Modifier, AppPage.BUTTONS, help = InputHelp.KEYS) }

    private companion object {
        val LANGUAGES = OfferedLanguage.all()
    }
}
