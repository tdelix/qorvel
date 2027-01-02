package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.device.EngineChoiceStore
import io.github.zimbrel.qorvel.core.device.IdleStopStore
import io.github.zimbrel.qorvel.core.device.ScreenMarginStore
import io.github.zimbrel.qorvel.core.device.SearchHistoryStore
import io.github.zimbrel.qorvel.core.device.SmallWindowStore
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.device.StartScreenStore
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.DeviceAnswer
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyPress
import io.github.zimbrel.qorvel.core.remote.MappingImport
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.core.remote.RemoteMappingFile
import io.github.zimbrel.qorvel.core.remote.RemoteStore
import io.github.zimbrel.qorvel.core.settings.DeviceCard
import io.github.zimbrel.qorvel.core.settings.DeviceSettingForm
import io.github.zimbrel.qorvel.core.settings.OwnSettingStore
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import io.github.zimbrel.qorvel.core.settings.SettingTarget
import io.github.zimbrel.qorvel.core.settings.settingTarget
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The settings of a television, changed there or written from the phone in the record of the television. Fictive values only. */
class DeviceSettingExchangeTest : SyncBench() {
    private fun text(value: String) = OverlayValue.Text(value)

    private fun number(value: Long) = OverlayValue.Integer(value)

    private val record get() = "device/${tv.id}"

    private fun card(version: String = "0.1") = DeviceCard("Fictive TV", version, DeviceSettingForm.OF_A_TV)

    private fun settling(body: suspend () -> Unit) = test {
        tv.card = card()
        body()
    }

    /** What [this] holds of the record of the television. */
    private suspend fun JournalBench.told(field: String): OverlayValue? = overlay.read(record)[field]?.value

    private suspend fun write(field: String, value: OverlayValue) {
        phone.overlay.write(record, mapOf(field to value))
    }

    /** Whether the television applied the last write that it answered; null without an answer. */
    private suspend fun answer(field: String): Boolean? = (phone.told("ack/$field") as? OverlayValue.Text)?.let { DeviceAnswer.decode(it.value)!!.isApplied }

    @Test
    fun whatIsChangedOnADeviceIsToldInItsRecordAlone() = settling {
        ScreenMarginStore(tv.settings).save(3)
        IdleStopStore(tv.settings).save(null)
        EngineChoiceStore(tv.settings).save(listOf(Channel("S", "one")), EngineChoice.LIBVLC)
        exchange()

        assertEquals(number(3), phone.told("set/screen_margin"))
        assertEquals(number(0), phone.told("set/idle_stop_hours"))
        assertEquals(text("libvlc"), phone.told("set/engine.channel/S/one"))
        // The phone keeps it, and does not use it.
        assertNull(phone.settings.get(ScreenMarginStore.SETTING_KEY))

        EngineChoiceStore(tv.settings).save(listOf(Channel("S", "one")), EngineChoice.AUTOMATIC)
        exchange()
        assertEquals(OverlayValue.Cleared, phone.told("set/engine.channel/S/one"))
    }

    @Test
    fun whatIsWrittenForADeviceIsAppliedAndAnsweredThenNobodySaysMore() = settling {
        exchange()
        write("set/start_screen", text("guide"))
        write("set/idle_stop_hours", number(0))
        exchange()

        assertEquals(StartScreen.GUIDE, StartScreenStore(tv.settings).load())
        assertEquals("", tv.settings.get(IdleStopStore.SETTING_KEY))
        assertEquals(true, answer("set/start_screen"))
        assertEquals(true, answer("set/idle_stop_hours"))
        val said = storage.entries.size
        repeat(3) { exchange() }
        assertEquals(said, storage.entries.size)
        assertSame()
    }

    @Test
    fun aValueThatADeviceCannotHaveChangesNothingAndIsRefused() = settling {
        val mapping = RemoteMappingFile.encode(RemoteMapping(global = mapOf(KeyPress(183, Gesture.SHORT) to RemoteAction.GUIDE)))
        tv.settings.put(RemoteStore.MAPPING_KEY, mapping)
        StartScreenStore(tv.settings).save(StartScreen.LIST)
        exchange()
        write("set/start_screen", text("cinema"))
        write("set/small_window", number(1))
        write("set/remote_mapping", text(mapping.replace("GUIDE", "LATER")))
        exchange()

        assertEquals(StartScreen.LIST, StartScreenStore(tv.settings).load())
        assertEquals(mapping, tv.settings.get(RemoteStore.MAPPING_KEY))
        assertNull(tv.settings.get("small_window"))
        for (field in listOf("set/start_screen", "set/small_window", "set/remote_mapping")) assertEquals(false, answer(field), field)
        // What it has is told again, in the place of what it refused.
        assertEquals(text("list"), phone.told("set/start_screen"))
        assertEquals(OverlayValue.Cleared, phone.told("set/small_window"))
        assertEquals(text(mapping), phone.told("set/remote_mapping"))
    }

    /** What a profile looked for is of this device alone: neither the devices of the household nor their storage hear of it. */
    @Test
    fun whatAProfileLookedForIsNeverTold() = settling {
        val searches = SearchHistoryStore(tv.settings)
        tv.profiles.ensureDefault()
        val profile = tv.profiles.current().id
        searches.add(profile, "zebrafilm", showsAdults = false)
        searches.add(profile, "zebranuit", showsAdults = true)
        IdleStopStore(tv.settings).save(null)
        exchange()
        searches.remove(profile, "zebranuit")
        exchange()

        assertEquals(number(0), phone.told("set/idle_stop_hours"), "what is to be told is")
        assertEquals(listOf("zebrafilm"), searches.follow(profile, showsAdults = true).first())
        assertHidden(phone, "zebra")
        assertNothingReadableIn(storage, "zebra")
        for (device in listOf(tv, phone)) {
            assertEquals(emptyList(), device.texts("SELECT field FROM overlay_field WHERE instr(field || record_id || ifnull(value_text, ''), 'search_history') + instr(ifnull(value_text, ''), 'zebra') > 0"))
        }
        assertEquals(emptyList(), phone.texts("SELECT key FROM device_setting WHERE instr(key, 'search_history') > 0"))
        // The two ways out of the settings of a device.
        for (form in DeviceSettingForm.OF_A_TV + DeviceSettingForm.OF_A_PHONE + DeviceSettingForm.OF_A_COMPUTER) assertFalse(SearchHistoryStore.KEY.startsWith(form.key), form.key)
        assertFalse(SearchHistoryStore.KEY.startsWith(OwnSettingStore.PREFIX))
    }

    /** All that a television tells, written as it is for a phone then for a computer: what they have is taken, the rest is refused and is nowhere. */
    @Test
    fun theSettingsOfATelevisionLeaveNoneThatAnotherDeviceDoesNotHave() = settling {
        val ofATelevision = mapOf(
            "set/screen_margin" to number(3), "set/start_screen" to text("guide"), "set/double_press_millis" to number(450),
            "set/remote_mapping" to text(RemoteMappingFile.encode(RemoteMapping(global = mapOf(KeyPress(183, Gesture.SHORT) to RemoteAction.GUIDE)))),
            "set/render_setting" to text("light"), "set/engine.channel/S/one" to text("libvlc"), "set/idle_stop_hours" to number(2),
        )
        val source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        val copied = ofATelevision.mapKeys { (field, _) -> field.replace("/S/", "/$source/") }
        fun kept() = copied.keys.filter { tv.settings.get(it.removePrefix("set/")) != null }.map { it.removePrefix("set/").substringBefore('.') }.toSet()

        tv.card = DeviceCard("Fictive computer", "0.1", DeviceSettingForm.OF_A_COMPUTER)
        exchange()
        phone.overlay.write(record, copied)
        exchange()
        assertEquals(setOf("idle_stop_hours", "start_screen", "render_setting"), kept())
        assertEquals(text("light"), phone.told("set/render_setting"))
        assertEquals(OverlayValue.Cleared, phone.told("set/engine.channel/$source/one"))

        tv.card = DeviceCard("Fictive phone", "0.1", DeviceSettingForm.OF_A_PHONE)
        phone.overlay.write(record, copied)
        exchange()
        assertEquals(setOf("idle_stop_hours", "start_screen", "render_setting", "engine"), kept())
        assertEquals(OverlayValue.Cleared, phone.told("set/screen_margin"))
    }

    @Test
    fun theSmallWindowOfAPhoneIsToldAndTakenAsOnOrOff() = settling {
        tv.card = DeviceCard("Fictive phone", "0.1", DeviceSettingForm.OF_A_PHONE)
        SmallWindowStore(tv.settings).save(false)
        exchange()
        assertEquals(number(0), phone.told("set/small_window"))
        write("set/small_window", number(1))
        exchange()
        assertEquals("true", tv.settings.get(SmallWindowStore.SETTING_KEY))
        write("set/small_window", number(2))
        exchange()
        assertEquals("true", tv.settings.get(SmallWindowStore.SETTING_KEY))
        assertEquals(false, answer("set/small_window"))
        assertEquals(number(1), phone.told("set/small_window"))
    }

    /** What is told, refused or written here is no news for the app. */
    @Test
    fun theAppIsToldOfWhatOthersChangedAloneAndOnce() = settling {
        ScreenMarginStore(tv.settings).save(3)
        exchange()
        assertEquals(emptyList(), tv.applied)
        write("set/start_screen", text("guide"))
        write("set/screen_margin", text("wide"))
        write("set/idle_stop_hours", number(2))
        exchange()
        assertEquals(setOf(StartScreenStore.SETTING_KEY, IdleStopStore.SETTING_KEY), tv.applied.single())
        exchange()
        assertEquals(1, tv.applied.size)
    }

    @Test
    fun whatIsBroughtBackWithinItsBoundsIsToldAsItIsKept() = settling {
        write("set/double_press_millis", number(900))
        exchange()

        assertEquals(600, RemoteStore(tv.settings).doublePressMillis())
        assertEquals(true, answer("set/double_press_millis"))
        assertEquals(number(600), phone.told("set/double_press_millis"))
    }

    /** Neither hears of the other before both have changed it. */
    @Test
    fun theLaterOfTwoChangesStaysOnBothSides() = settling {
        exchange()
        ScreenMarginStore(tv.settings).save(1)
        clock.instant += 1.minutes
        write("set/screen_margin", number(2))
        clock.instant += 1.minutes
        exchange()
        assertEquals(2, ScreenMarginStore(tv.settings).load())
        assertEquals(number(2), phone.told("set/screen_margin"))

        write("set/screen_margin", number(3))
        clock.instant += 1.minutes
        ScreenMarginStore(tv.settings).save(4)
        clock.instant += 1.minutes
        exchange()
        assertEquals(4, ScreenMarginStore(tv.settings).load())
        assertEquals(number(4), phone.told("set/screen_margin"))
    }

    /** The television told its change late: the phone wrote after the change, and before it was told. */
    @Test
    fun aChangeIsDatedFromWhenItWasMade() = settling {
        exchange()
        ScreenMarginStore(tv.settings).save(1)
        clock.instant += 1.minutes
        write("set/screen_margin", number(2))
        clock.instant += 1.minutes
        // Before the phone is heard.
        open(tv)
        exchange()
        assertEquals(2, ScreenMarginStore(tv.settings).load())
    }

    /** The first write is applied long after it was made: the second one, made before that, is no older for it. */
    @Test
    fun aWriteMadeBeforeAFormerOneWasAppliedIsAppliedToo() = settling {
        exchange()
        write("set/screen_margin", number(2))
        open(phone)
        clock.instant += 1.minutes
        write("set/screen_margin", number(3))
        clock.instant += 1.minutes
        open(tv)
        assertEquals(2, ScreenMarginStore(tv.settings).load())
        exchange()
        assertEquals(3, ScreenMarginStore(tv.settings).load())
    }

    /** [changing] runs on the television, not in reach of the storage, while its clock is a year ahead; the time is right again after it. */
    private suspend fun aYearAhead(changing: suspend () -> Unit) {
        tv = JournalBench.launch(tv.driver, SettableClock().also { it.instant = clock.instant + 365.days }, io).also { it.card = card() }
        changing()
        tv = JournalBench.launch(tv.driver, clock, io).also { it.card = card() }
    }

    /** The date of the setting is still to come: it does not make it later than what is written since. */
    @Test
    fun aSettingToldWithADateStillToComeYieldsToTheNextWrite() = settling {
        exchange()
        aYearAhead {
            ScreenMarginStore(tv.settings).save(4)
            tv.exchangeOf(card()).settle()
        }
        exchange()
        assertEquals(number(4), phone.told("set/screen_margin"))

        clock.instant += 1.minutes
        write("set/screen_margin", number(2))
        exchange()
        assertEquals(2, ScreenMarginStore(tv.settings).load())
        assertEquals(true, answer("set/screen_margin"))
        assertEquals(number(2), phone.told("set/screen_margin"))
        assertSame()
    }

    /** The clock values of the television are ahead as well when it hears of the write, those of what else it changed meanwhile. */
    @Test
    fun aSettingWithADateStillToComeThatWasNotToldYieldsToAWrite() = settling {
        exchange()
        aYearAhead {
            ScreenMarginStore(tv.settings).save(4)
            tv.overlay.write("channel_meta/S/one", mapOf("name" to text("One")))
        }
        clock.instant += 1.minutes
        write("set/screen_margin", number(2))
        open(phone)
        exchange()
        assertEquals(2, ScreenMarginStore(tv.settings).load())
        assertEquals(true, answer("set/screen_margin"))
        assertEquals(number(2), phone.told("set/screen_margin"))
        assertSame()
    }

    @Test
    fun aDeviceSaysWhatItIsAndAgainOnlyWhenThatChanges() = settling {
        exchange()
        assertEquals(text("Fictive TV"), phone.told("about/model"))
        val before = phone.overlay.read(record)
        clock.instant += 1.minutes
        exchange()
        assertEquals(before, phone.overlay.read(record))

        tv.card = card("0.2")
        tv.settings.put("render_level", "rich")
        exchange()
        val after = phone.overlay.read(record)
        assertEquals(setOf("about/app_version", "about/render_level"), after.keys.filterTo(HashSet()) { after[it] != before[it] })
        assertEquals(text("rich"), after["about/render_level"]?.value)
    }

    @Test
    fun nothingOfTheAppAloneIsTold() = settling {
        // Those that the exchange itself reads are there already, or would stop it.
        SettingRegistry.DEVICE_STATE.filterNot { it.startsWith("vault_") || it.startsWith("hlc_") || it == "clock_skew_ms" }.forEach { tv.settings.put(it, "1") }
        ScreenMarginStore(tv.settings).save(1)
        exchange()
        assertEquals(setOf("set/screen_margin", "about/model", "about/app_version", "about/settings"), phone.overlay.read(record).keys)
    }

    @Test
    fun aValueOfItsOwnGoesBothWays() = settling {
        tv.profiles.ensureDefault()
        val profile = tv.profiles.current().id
        val accent = SettingTarget(assertNotNull(SettingRegistry.ALL.find("accent")), profile)
        val field = "own/profile/$profile/accent"
        tv.ownSettings.keep(accent, shared = null)
        exchange()
        assertEquals(text(""), phone.told(field), "the default, whatever the others share")

        write(field, text("#102030"))
        exchange()
        assertEquals(text("#102030"), tv.ownSettings.valueOf(accent, shared = null))
        write(field, number(3))
        exchange()
        assertEquals(false, answer(field))
        assertEquals(text("#102030"), tv.ownSettings.valueOf(accent, shared = null))
        write(field, OverlayValue.Cleared)
        exchange()
        assertEquals(false, tv.ownSettings.isOwn(accent))

        // Its profile may be on its way.
        write("own/profile/later/accent", text("#102030"))
        exchange()
        assertNull(answer("own/profile/later/accent"))
    }

    /** A screen writes both of a pair of settings: the one that it leaves as it was is not changed there, and what another device made of it meanwhile stays. */
    @Test
    fun theSettingBesideTheOneThatIsChangedStaysOlderThanWhatIsWrittenElsewhere() = settling {
        tv.profiles.ensureDefault()
        val profile = tv.profiles.current().id
        tv.profiles.setColors(profile, "#5b7cfa", "slate")
        tv.profiles.setTrackLanguages(profile, listOf("fr"), listOf("nl"))
        for (key in listOf("accent", "background", "audio_languages", "subtitle_languages")) tv.ownSettings.keep(settingTarget(key, profile), shared = null)
        tv.profiles.setColors(profile, "#5b7cfa", "slate")
        tv.profiles.setTrackLanguages(profile, listOf("fr"), listOf("nl"))
        exchange()

        clock.instant += 1.minutes
        write("own/profile/$profile/accent", text("#102030"))
        write("own/profile/$profile/subtitle_languages", text("none"))
        clock.instant += 1.minutes
        tv.profiles.setColors(profile, "#5b7cfa", "ink")
        tv.profiles.setTrackLanguages(profile, listOf("de"), listOf("nl"))
        clock.instant += 1.minutes
        exchange()

        val shown = tv.profiles.current()
        assertEquals(listOf("#102030", "ink"), listOf(shown.accent, shown.background))
        assertEquals(listOf("de") to emptyList(), shown.audioLanguages to shown.subtitleLanguages)
        assertEquals(text("ink"), phone.told("own/profile/$profile/background"))
        assertEquals(text("#102030"), phone.told("own/profile/$profile/accent"))
    }

    /** The empty text that says it in the record of the profile says here that nothing is chosen. */
    @Test
    fun noSubtitlesOfItsOwnIsToldApartFromNothingChosen() = settling {
        tv.profiles.ensureDefault()
        val profile = tv.profiles.current().id
        val subtitles = SettingTarget(assertNotNull(SettingRegistry.ALL.find("subtitle_languages")), profile)
        val field = "own/profile/$profile/subtitle_languages"
        fun shown() = tv.profiles.current().subtitleLanguages
        tv.ownSettings.keep(subtitles, shared = null)
        exchange()
        assertEquals(text(""), phone.told(field))

        clock.instant += 1.minutes
        tv.profiles.setTrackLanguages(profile, audio = null, subtitles = emptyList())
        exchange()
        assertEquals(text("none"), phone.told(field))
        assertEquals(emptyList(), shown())

        clock.instant += 1.minutes
        write(field, text(""))
        exchange()
        assertEquals(true, answer(field))
        assertNull(shown(), "as the device")
        assertEquals(text(""), phone.told(field))

        clock.instant += 1.minutes
        write(field, text("none"))
        exchange()
        assertEquals(true, answer(field))
        assertEquals(emptyList(), shown())
        assertEquals(text("none"), phone.told(field))
        val said = storage.entries.size
        exchange()
        assertEquals(said, storage.entries.size)
    }

    /** Every other setting has no such value, and the profile that all share says it by an empty text. */
    @Test
    fun noneIsAValueOfTheSubtitlesAlone() = settling {
        tv.profiles.ensureDefault()
        val profile = tv.profiles.current().id
        for (key in listOf("audio_languages", "ui_language")) {
            write("own/profile/$profile/$key", text("none"))
            exchange()
            assertEquals(false, answer("own/profile/$profile/$key"), key)
        }
        clock.instant += 1.minutes
        tv.profiles.setTrackLanguages(profile, audio = null, subtitles = emptyList())
        exchange()
        assertEquals(text(""), phone.overlay.read("profile/$profile")["subtitle_languages"]?.value)
    }

    @Test
    fun aMappingLongerThanADeviceKeepsIsRefused() = settling {
        val mapping = RemoteMappingFile.encode(RemoteMapping(global = mapOf(KeyPress(183, Gesture.SHORT) to RemoteAction.GUIDE)))
        val longest = mapping.padEnd(64 * 1024)
        write("set/remote_mapping", text(longest))
        exchange()
        assertEquals(true, answer("set/remote_mapping"))

        write("set/remote_mapping", text("$longest "))
        exchange()
        assertEquals(false, answer("set/remote_mapping"))
        assertEquals(longest, tv.settings.get(RemoteStore.MAPPING_KEY))
        assertEquals(text(longest), phone.told("set/remote_mapping"))
    }

    /** The rest of the mapping is taken, and the answer has what the device made of it: whoever wrote it sees that the key is not there. */
    @Test
    fun aKeyThatKeepsItsRoleIsLeftOutOfAMappingAndTheAnswerShowsIt() = settling {
        fun entry(context: String, key: Int, action: String) = """{"context":"$context","key":$key,"gesture":"SHORT","action":"$action"}"""
        fun mapping(vararg entries: String) = """{"format":1,"overrides":[${entries.joinToString()}],"global":[]}"""
        val free = entry("live", 184, "GUIDE")
        val rest = assertIs<MappingImport.Accepted>(RemoteMappingFile.decode(mapping(free))).mapping
        write("set/remote_mapping", text(mapping(entry("guide", 23, "EXIT"), free)))
        exchange()

        assertEquals(true, answer("set/remote_mapping"))
        assertEquals(RemoteMappingFile.encode(rest), tv.settings.get(RemoteStore.MAPPING_KEY))
        assertEquals(text(RemoteMappingFile.encode(rest)), phone.told("set/remote_mapping"))
    }

    /** Counted in bytes: an accented letter takes two. */
    @Test
    fun aTextOfItsOwnLongerThanADeviceKeepsIsRefused() = settling {
        tv.profiles.ensureDefault()
        val profile = tv.profiles.current().id
        val audio = SettingTarget(assertNotNull(SettingRegistry.ALL.find("audio_languages")), profile)
        val field = "own/profile/$profile/audio_languages"
        exchange()
        // 1,024 letters.
        val longest = "fr,".repeat(339) + "fr-abcd"
        write(field, text(longest))
        exchange()
        assertEquals(true, answer(field))

        write(field, text("${longest}a"))
        exchange()
        assertEquals(false, answer(field))
        assertEquals(text(longest), tv.ownSettings.valueOf(audio, shared = null))
        assertEquals(text(longest), phone.told(field))
    }

    /** As under `set/`: a colour or a language that this version does not know would be shown by no screen. */
    @Test
    fun aValueOfItsOwnThatADeviceCannotShowChangesNothingAndIsRefused() = settling {
        tv.profiles.ensureDefault()
        val profile = tv.profiles.current().id
        val possible = mapOf(
            "profile/$profile/accent" to text("#5b7cfa"), "profile/$profile/background" to text("slate"), "profile/$profile/ui_language" to text("de"),
            "profile/$profile/audio_languages" to text("nl-BE,fr"), "layout/$profile/ranking" to text("theme"), "layout/$profile/group_mode" to text("country"),
            "layout/$profile/show_numbers" to number(1),
        )
        exchange()
        possible.forEach { (setting, value) -> write("own/$setting", value) }
        exchange()
        for (setting in possible.keys) assertEquals(true, answer("own/$setting"), setting)

        write("own/profile/$profile/accent", text("red"))
        write("own/profile/$profile/background", text("sepia"))
        write("own/profile/$profile/ui_language", text("it"))
        write("own/profile/$profile/audio_languages", text("no language"))
        write("own/layout/$profile/ranking", text("alphabet"))
        write("own/layout/$profile/group_mode", number(1))
        write("own/layout/$profile/show_numbers", number(2))
        exchange()
        for ((setting, value) in possible) {
            assertEquals(false, answer("own/$setting"), setting)
            assertEquals(value, phone.told("own/$setting"), "$setting is told again")
        }
        val shown = tv.profiles.current()
        assertEquals(listOf("#5b7cfa", "slate", "de"), listOf(shown.accent, shown.background, shown.uiLanguage))
        assertEquals(listOf("nl-BE", "fr"), shown.audioLanguages)
        assertEquals(ChannelRanking.THEME, tv.editor.profile(profile).layout().ranking)
    }

    /** Those it has still change. */
    @Test
    fun aDeviceTakesNoMoreEnginesOfASourceThanItKeeps() = settling {
        val source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        EngineChoiceStore(tv.settings).save((1..999).map { Channel(source, "c$it") }, EngineChoice.MEDIA3)
        exchange()
        val field = "set/engine.channel/$source"
        write("$field/last", text("libvlc"))
        exchange()
        assertEquals(true, answer("$field/last"))

        write("$field/more", text("libvlc"))
        write("$field/c1", text("libvlc"))
        exchange()
        assertEquals(false, answer("$field/more"))
        assertEquals(OverlayValue.Cleared, phone.told("$field/more"))
        assertEquals(true, answer("$field/c1"))
        val kept = EngineChoiceStore(tv.settings).all()
        assertEquals(1_000, kept.size)
        assertEquals(EngineChoice.LIBVLC, kept[Channel(source, "c1")])
        assertNull(kept[Channel(source, "more")])
    }

    @Test
    fun aDeviceThatTookAnotherPlaceTellsAllAndTakesNothingOfTheFormerRecord() = settling {
        ScreenMarginStore(tv.settings).save(1)
        exchange()
        write("set/screen_margin", number(4))
        open(phone)
        // It hears of it, and does nothing about it.
        tv.card = null
        open(tv)
        assertEquals(number(4), tv.told("set/screen_margin"))
        val other = "5c0f7a52-9d1e-4b7c-8a06-5e2d41b9c7f4"
        tv.exchangeOf(card(), DeviceIdentity(other)).settle()

        assertEquals(1, ScreenMarginStore(tv.settings).load())
        assertEquals(number(1), tv.overlay.read("device/${other.replace("-", "")}")["set/screen_margin"]?.value)
    }

    @Test
    fun aChangeLeavesAtOnceWhileTheAppIsOpen() = settling {
        val app = scope.launch { tv.engine(storage).run() }
        delay(5.seconds)
        ScreenMarginStore(tv.settings).save(2)
        delay(5.seconds)
        app.cancelAndJoin()
        open(phone)
        assertEquals(number(2), phone.told("set/screen_margin"))
    }
}
