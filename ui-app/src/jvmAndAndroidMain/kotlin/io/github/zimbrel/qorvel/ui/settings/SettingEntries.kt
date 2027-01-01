package io.github.zimbrel.qorvel.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.core.db.RenameProposal
import io.github.zimbrel.qorvel.core.db.SetAsideCopy
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.profile.WhoWatchesStore
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.help_keys_title
import io.github.zimbrel.qorvel.resources.settings_clear_recent_ask
import io.github.zimbrel.qorvel.resources.settings_clear_recent_ask_message
import io.github.zimbrel.qorvel.resources.settings_clear_recent_confirm
import io.github.zimbrel.qorvel.resources.settings_clear_recent_done
import io.github.zimbrel.qorvel.resources.settings_copy_ask
import io.github.zimbrel.qorvel.resources.settings_copy_ask_message
import io.github.zimbrel.qorvel.resources.settings_copy_delete
import io.github.zimbrel.qorvel.resources.settings_copy_deleted
import io.github.zimbrel.qorvel.resources.settings_copy_size
import io.github.zimbrel.qorvel.resources.settings_crash_export_none
import io.github.zimbrel.qorvel.resources.settings_holds_audio
import io.github.zimbrel.qorvel.resources.settings_holds_colors
import io.github.zimbrel.qorvel.resources.settings_holds_effects
import io.github.zimbrel.qorvel.resources.settings_holds_exports
import io.github.zimbrel.qorvel.resources.settings_holds_gestures
import io.github.zimbrel.qorvel.resources.settings_holds_hidden
import io.github.zimbrel.qorvel.resources.settings_holds_idle_stop
import io.github.zimbrel.qorvel.resources.settings_holds_interface
import io.github.zimbrel.qorvel.resources.settings_holds_language
import io.github.zimbrel.qorvel.resources.settings_holds_names
import io.github.zimbrel.qorvel.resources.settings_holds_no_guide
import io.github.zimbrel.qorvel.resources.settings_holds_numbers
import io.github.zimbrel.qorvel.resources.settings_holds_profiles
import io.github.zimbrel.qorvel.resources.settings_holds_qualities
import io.github.zimbrel.qorvel.resources.settings_holds_small_window
import io.github.zimbrel.qorvel.resources.settings_holds_sources
import io.github.zimbrel.qorvel.resources.settings_holds_subtitles
import io.github.zimbrel.qorvel.resources.settings_holds_test_versions
import io.github.zimbrel.qorvel.resources.settings_holds_update
import io.github.zimbrel.qorvel.resources.settings_holds_who
import io.github.zimbrel.qorvel.resources.settings_numbers_about_touch
import io.github.zimbrel.qorvel.resources.settings_numbers_hidden
import io.github.zimbrel.qorvel.resources.settings_numbers_shown
import io.github.zimbrel.qorvel.resources.settings_off
import io.github.zimbrel.qorvel.resources.settings_on
import io.github.zimbrel.qorvel.resources.settings_to_review
import io.github.zimbrel.qorvel.resources.settings_update_busy
import io.github.zimbrel.qorvel.resources.settings_update_failed
import io.github.zimbrel.qorvel.resources.settings_update_installed
import io.github.zimbrel.qorvel.resources.settings_update_latest
import io.github.zimbrel.qorvel.resources.settings_update_no_answer
import io.github.zimbrel.qorvel.resources.settings_update_search
import io.github.zimbrel.qorvel.resources.settings_update_searching
import io.github.zimbrel.qorvel.resources.settings_update_up_to_date
import io.github.zimbrel.qorvel.resources.settings_version
import io.github.zimbrel.qorvel.resources.update_offer_message
import io.github.zimbrel.qorvel.resources.update_offer_title
import io.github.zimbrel.qorvel.tv.organize.SameList
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.settings.ownLines
import io.github.zimbrel.qorvel.tv.ui.sentences
import io.github.zimbrel.qorvel.tv.ui.text.megabytes
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.update.UpdateSearch
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.AppPage
import io.github.zimbrel.qorvel.ui.GuideGapsSource
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.LocalViewerLocale
import io.github.zimbrel.qorvel.ui.OnDeparture
import io.github.zimbrel.qorvel.ui.PlaybackSettings
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.WhoSettings
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.profiles.rememberPinnedChanges
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the app tells of the hands: what a finger does, or what the keys and the mouse do. */
enum class InputHelp { TOUCH, KEYS }

/** What the app has to set, beside what every app has: null, or empty, where it has it not. See [io.github.zimbrel.qorvel.ui.AppRoot]. */
internal class SettingsOffers(
    val editing: ListEditing? = null, val playback: PlaybackSettings? = null, val offersProfiles: Boolean = false, val languages: List<OfferedLanguage> = emptyList(), val export: ChannelExport? = null,
    val rendering: RenderingSettings? = null, val interfaces: InterfaceSettings? = null, val who: WhoSettings? = null, val updates: UpdateSettings? = null, val help: InputHelp? = null,
    val crashes: CrashReportExport? = null,
)

/** What a touch on a setting does: opens its page, turns it on or off, does something at once or once it is confirmed, or nothing. */
internal enum class SettingTouch { LEADS, SWITCHES, ACTS, NONE }

/** The line of a [setting]: its [value], and [about], what it does, where no page of its own tells it. [isOn] is null until it is read; what comes of it [isTold] aloud; [inShort] names it under its section. [title] is that of the setting, but where this device has less of it. */
internal class SettingEntry(
    val setting: Setting, val touch: SettingTouch, val value: String? = null, val about: String? = null, val isOn: Boolean? = null, val isTold: Boolean = false,
    val inShort: StringResource? = setting.inShort, val title: StringResource = setting.title, val onTouch: () -> Unit = {},
)

/** A [section] this device has, with the settings it has of it; [holds] names the first of them. */
internal class ShownSection(val section: SettingsSection, val entries: List<SettingEntry>, val holds: String)

/** The [sections] this device has, whether the last change could not be made, what came of the last gesture, and [areOwn], which of the shared settings this device keeps for itself, by key: null while it shares none. */
internal class ShownSettings(val sections: List<ShownSection>, val isNotMade: Boolean, val said: String?, val areOwn: Map<String, Boolean>?)

/** The settings this device has, as they are for [profile] while [page] shows, and what asks before some of them. A setting is on the screens by being here alone. */
@Composable
internal fun shownSettings(data: AppData, offers: SettingsOffers, profile: ViewerProfile?, pin: PinSource?, gaps: GuideGapsSource, same: SameList?, renames: List<RenameProposal>?, page: AppPage, onOpen: (AppPage) -> Unit): ShownSettings {
    var isNotMade by remember(page) { mutableStateOf(false) }
    var said by remember(page) { mutableStateOf<StringResource?>(null) }
    // The name of a file, which is the same in every language.
    var savedAs by remember(page) { mutableStateOf<String?>(null) }
    var asked by remember(page) { mutableStateOf<Setting?>(null) }
    // Whoever comes back may not be the one who was asked.
    OnDeparture { asked = null }
    val scope = rememberCoroutineScope()
    val changes = rememberPinnedChanges(pin)

    fun came(end: SettingEnd, then: () -> Unit) {
        isNotMade = end != SettingEnd.DONE
        if (!isNotMade) then()
    }
    // Of the profile: asked for here, a screen left at once would never start it.
    fun change(end: Deferred<SettingEnd>, then: () -> Unit) {
        said = null
        savedAs = null
        scope.launch { came(end.await(), then) }
    }
    // Of the device: a child gives its PIN.
    fun changeDevice(write: (PinPass?) -> Deferred<SettingEnd>, then: () -> Unit = {}) {
        said = null
        savedAs = null
        changes(write) { came(it, then) }
    }

    val formats = LocalUiFormats.current
    val reader = LocalViewerLocale.current
    val entries = mutableListOf<SettingEntry>()
    fun leads(setting: Setting, to: AppPage, value: String?) { entries += SettingEntry(setting, SettingTouch.LEADS, value) { onOpen(to) } }

    offers.playback?.let { playback ->
        if (playback.offersTracks) {
            leads(Setting.SUBTITLES, AppPage.SUBTITLES, subtitlesInUse(profile?.subtitleLanguages))
            leads(Setting.AUDIO, AppPage.AUDIO, audioInUse(profile?.audioLanguages?.firstOrNull()))
        }
        playback.smallWindow?.let { window ->
            val isOn by produceState<Boolean?>(null, playback) { window.collect { value = it } }
            entries += switch(Setting.SMALL_WINDOW, isOn) { changeDevice({ pass -> playback.chooseSmallWindow(!it, pass) }) }
        }
        leads(Setting.IDLE_STOP, AppPage.IDLE_STOP, playback.idleHours()?.let { idleStopText(it.hours) })
        playback.startScreen?.let { leads(Setting.START_SCREEN, AppPage.START, playback.opensOn()?.let { on -> stringResource(on.title) }) }
    }

    var numbers by remember(data, profile?.id) { mutableStateOf<Boolean?>(null) }
    var qualities by remember(data, profile?.id) { mutableStateOf<Boolean?>(null) }
    var names by remember(data, profile?.id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(data, profile?.id) {
        // Another device may change them, or this one take again what the others have.
        data.settingsChanged().collect {
            numbers = data.showsNumbers()
            qualities = data.groupsVariants()
            names = data.simplifiesNames()
        }
    }
    offers.editing?.let { editing ->
        val hidden by remember(editing) { editing.hidden }.collectAsState(null)
        leads(Setting.HIDDEN_ITEMS, AppPage.HIDDEN, hidden?.let { formats.number(it.size) })
        leads(Setting.GROUPS, AppPage.GROUPS, null)
        leads(Setting.RENAMES, AppPage.RENAMES, renames?.let { toReview(it.size) })
        // With several sources alone.
        same?.let { its -> leads(Setting.SAME_CHANNELS, AppPage.SAME, its.asked?.let { toReview(it) }) }
        entries += SettingEntry(Setting.CLEAR_RECENT, SettingTouch.ACTS, about = stringResource(Setting.CLEAR_RECENT.about)) { asked = Setting.CLEAR_RECENT }
        entries += switch(
            Setting.NUMBERS, numbers, stringResource(Res.string.settings_numbers_about_touch),
            value = numbers?.let { stringResource(if (it) Res.string.settings_numbers_shown else Res.string.settings_numbers_hidden) },
        ) { change(data.showNumbers(!it)) { numbers = !it } }
    }
    // Looked for among all the channels: where it is told alone.
    val unmatched by produceState<Int?>(null, gaps, page == AppPage.ORGANISE) { if (page == AppPage.ORGANISE) gaps.gaps.collect { value = it.unmatched.size } }
    leads(Setting.NO_GUIDE, AppPage.GAPS, unmatched?.let { formats.number(it) })
    entries += switch(Setting.QUALITIES, qualities) { change(data.groupVariants(!it)) { qualities = !it } }
    entries += switch(Setting.SHORT_NAMES, names) { change(data.simplifyNames(!it)) { names = !it } }
    val reminders by produceState<Int?>(null, data, profile?.id) { data.reminders(reader.language).collect { value = it.size } }
    leads(Setting.REMINDERS, AppPage.REMINDERS, reminders?.let { formats.number(it) })

    leads(Setting.COLORS, AppPage.COLORS, stringResource(ChosenColors.of(profile?.accent, profile?.background).background.title))
    if (offers.languages.isNotEmpty()) leads(Setting.LANGUAGE, AppPage.LANGUAGE, languageInUse(offers.languages, profile?.uiLanguage))
    offers.interfaces?.let { leads(Setting.INTERFACE, AppPage.INTERFACE, interfaceInUse(it.setting.collectAsState().value)) }
    offers.rendering?.let { leads(Setting.EFFECTS, AppPage.LEVEL, it.inUse()) }

    offers.help?.let { help ->
        val named = if (help == InputHelp.KEYS) Res.string.help_keys_title else Res.string.settings_holds_gestures
        entries += SettingEntry(Setting.GESTURE_HELP, SettingTouch.LEADS, inShort = named) { onOpen(AppPage.BUTTONS) }
    }

    if (offers.offersProfiles && profile != null) leads(Setting.PROFILES, AppPage.PROFILES, profileDisplayName(profile.name))
    leads(Setting.SOURCES, AppPage.SOURCES, null)
    offers.who?.let { who ->
        val profiles by remember(data) { data.viewers.source.all }.collectAsState(emptyList())
        if (profiles.size >= WhoWatchesStore.PROFILES) entries += switch(Setting.WHO_WATCHES, who.isOn.collectAsState().value) { changeDevice({ pass -> who.change(!it, pass) }) }
    }

    if (data.household != null) leads(Setting.VAULT, AppPage.VAULT, null)
    val areOwn by produceState<Map<String, Boolean>?>(null, data) { data.ownSettings().collect { value = it } }
    areOwn?.let { own -> leads(Setting.OWN_SETTINGS, AppPage.OWN_SETTINGS, formats.number(ownLines(own).count { it.isOwn })) }

    entries += updateEntry(data.appVersion, offers.updates)
    offers.updates?.let { updates ->
        var takes by remember(updates) { mutableStateOf<Boolean?>(null) }
        LaunchedEffect(updates) { takes = updates.takesTestVersions() }
        entries += switch(Setting.TEST_VERSIONS, takes) { changeDevice({ pass -> updates.takeTestVersions(!it, pass) }) { takes = !it } }
    }
    offers.export?.let { export ->
        entries += SettingEntry(Setting.EXPORT_CHANNELS, SettingTouch.ACTS, about = stringResource(Setting.EXPORT_CHANNELS.about)) { changeDevice(export.write) { scope.launch { isNotMade = !export.share(); savedAs = export.savedAs() } } }
    }
    offers.crashes?.let { crashes ->
        entries += SettingEntry(Setting.CRASH_REPORTS, SettingTouch.ACTS, about = stringResource(Setting.CRASH_REPORTS.about)) {
            changeDevice(crashes::write) {
                scope.launch {
                    when (val end = crashes.handOver()) {
                        CrashHandover.None -> said = Res.string.settings_crash_export_none
                        CrashHandover.Failed -> isNotMade = true
                        is CrashHandover.Done -> savedAs = end.path
                    }
                }
            }
        }
    }
    var copy by remember(data) { mutableStateOf<SetAsideCopy?>(null) }
    LaunchedEffect(data) { copy = data.damagedCopy() }
    copy?.let {
        entries += SettingEntry(
            Setting.DAMAGED_COPY, SettingTouch.ACTS, stringResource(Res.string.settings_copy_size, megabytes(it.bytes)), stringResource(Setting.DAMAGED_COPY.about, formats.date(it.since), megabytes(it.bytes)),
        ) { asked = Setting.DAMAGED_COPY }
    }

    when (asked) {
        Setting.CLEAR_RECENT -> Question(
            stringResource(Res.string.settings_clear_recent_ask), stringResource(Res.string.settings_clear_recent_ask_message), stringResource(Res.string.settings_clear_recent_confirm),
            onCancel = { asked = null },
        ) { asked = null; change(data.clearRecent()) { said = Res.string.settings_clear_recent_done } }
        Setting.DAMAGED_COPY -> Question(
            stringResource(Res.string.settings_copy_ask), stringResource(Res.string.settings_copy_ask_message), stringResource(Res.string.settings_copy_delete),
            onCancel = { asked = null },
        ) { asked = null; changeDevice(data::deleteDamagedCopy) { copy = null; said = Res.string.settings_copy_deleted } }
        else -> Unit
    }

    val isWaiting = offers.updates?.waiting?.collectAsState()?.value != null
    return ShownSettings(shownSections(entries, isWaiting), isNotMade, said?.let { stringResource(it) } ?: savedAs, areOwn)
}

@Composable
private fun toReview(count: Int): String = LocalUiFormats.current.number(count).let { if (count == 0) it else stringResource(Res.string.settings_to_review, it) }

/** [entries] where [SettingsSection] puts them, none of them empty; the version that [isWaiting] is told from the first page on. */
@Composable
internal fun shownSections(entries: List<SettingEntry>, isWaiting: Boolean = false): List<ShownSection> {
    val had = entries.associateBy { it.setting }
    val reader = LocalViewerLocale.current
    return SettingsSection.entries.mapNotNull { section ->
        val its = section.settings.mapNotNull(had::get)
        if (its.isEmpty()) return@mapNotNull null
        val named = its.mapNotNull { if (isWaiting && it.setting == Setting.UPDATE) Res.string.update_offer_title else it.inShort }.take(NAMED)
        ShownSection(section, its, named.map { stringResource(it) }.joinToString(", ").replaceFirstChar { it.titlecase(reader) })
    }
}

/** A setting that is on or off, what it does under its name: nothing tells it elsewhere. */
@Composable
private fun switch(setting: Setting, isOn: Boolean?, about: String = stringResource(setting.about), value: String? = isOn?.let { stringResource(if (it) Res.string.settings_on else Res.string.settings_off) }, onTouch: (isOn: Boolean) -> Unit) =
    SettingEntry(setting, SettingTouch.SWITCHES, value, about, isOn) { isOn?.let(onTouch) }

/** The version of the app and, where it updates itself, the one that waits for an answer, or the search for one: a touch leads to it. */
@Composable
private fun updateEntry(version: String, updates: UpdateSettings?): SettingEntry {
    // Nothing here updates it: the version is all there is to tell.
    if (updates == null) return SettingEntry(Setting.UPDATE, SettingTouch.NONE, version, inShort = Res.string.settings_version, title = Res.string.settings_version)
    val waiting = updates.waiting.collectAsState().value
    var isSearching by remember(updates) { mutableStateOf(false) }
    var searched by remember(updates) { mutableStateOf<UpdateSearch?>(null) }
    val scope = rememberCoroutineScope()
    if (waiting != null && !isSearching) return SettingEntry(
        Setting.UPDATE, SettingTouch.LEADS, version, stringResource(Res.string.update_offer_message, waiting.versionName, megabytes(waiting.size)), onTouch = updates.show,
    )
    val came = if (isSearching) null else searched
    val inItsPlace = if (isSearching) Res.string.settings_update_searching else if (came == UpdateSearch.UP_TO_DATE) Res.string.settings_update_latest else null
    val about = stringResource(came?.said ?: Res.string.settings_update_search)
    return SettingEntry(
        Setting.UPDATE, SettingTouch.ACTS, inItsPlace?.let { stringResource(it) } ?: version,
        // The version installed is always there, beside the name or under it.
        if (inItsPlace == null) about else sentences(listOf(about, stringResource(Res.string.settings_update_installed, version))), isTold = true,
    ) {
        if (isSearching) return@SettingEntry
        isSearching = true
        searched = null
        // Asked for here: the check goes on whatever becomes of the screen.
        val end = updates.search()
        scope.launch {
            try {
                searched = end.await()
                if (searched == UpdateSearch.OFFERED) updates.show()
            } finally {
                isSearching = false
            }
        }
    }
}

/** Never an address nor what a server answered; an offer opens its own window. */
private val UpdateSearch.said: StringResource?
    get() = when (this) {
        UpdateSearch.OFFERED -> null
        UpdateSearch.UP_TO_DATE -> Res.string.settings_update_up_to_date
        UpdateSearch.NO_ANSWER -> Res.string.settings_update_no_answer
        UpdateSearch.FAILED -> Res.string.settings_update_failed
        UpdateSearch.BUSY -> Res.string.settings_update_busy
    }

/** Where it opens. */
internal val SettingsSection.page: AppPage
    get() = when (this) {
        SettingsSection.PLAYBACK -> AppPage.PLAYBACK
        SettingsSection.ORGANISE -> AppPage.ORGANISE
        SettingsSection.CHANNELS -> AppPage.CHANNELS
        SettingsSection.APPEARANCE -> AppPage.APPEARANCE
        SettingsSection.BUTTONS -> AppPage.BUTTONS
        SettingsSection.PEOPLE -> AppPage.PEOPLE
        SettingsSection.APPLICATION -> AppPage.APPLICATION
    }

internal val SettingsSection.sign: Sign
    get() = when (this) {
        SettingsSection.PLAYBACK -> Sign.PLAY
        SettingsSection.ORGANISE -> Sign.GROUP
        SettingsSection.CHANNELS -> Sign.LIST
        SettingsSection.APPEARANCE -> Sign.APPEARANCE
        SettingsSection.BUTTONS -> Sign.HELP
        SettingsSection.PEOPLE -> Sign.PROFILE
        SettingsSection.APPLICATION -> Sign.ABOUT
    }

/** How the line under its section names it; null where it is not worth a word, or where only a TV has it. */
private val Setting.inShort: StringResource?
    get() = when (this) {
        Setting.SUBTITLES -> Res.string.settings_holds_subtitles
        Setting.AUDIO -> Res.string.settings_holds_audio
        Setting.SMALL_WINDOW -> Res.string.settings_holds_small_window
        Setting.IDLE_STOP -> Res.string.settings_holds_idle_stop
        Setting.HIDDEN_ITEMS -> Res.string.settings_holds_hidden
        Setting.NO_GUIDE -> Res.string.settings_holds_no_guide
        Setting.NUMBERS -> Res.string.settings_holds_numbers
        Setting.QUALITIES -> Res.string.settings_holds_qualities
        Setting.SHORT_NAMES -> Res.string.settings_holds_names
        Setting.COLORS -> Res.string.settings_holds_colors
        Setting.LANGUAGE -> Res.string.settings_holds_language
        Setting.INTERFACE -> Res.string.settings_holds_interface
        Setting.EFFECTS -> Res.string.settings_holds_effects
        Setting.PROFILES -> Res.string.settings_holds_profiles
        Setting.SOURCES -> Res.string.settings_holds_sources
        Setting.WHO_WATCHES -> Res.string.settings_holds_who
        Setting.UPDATE -> Res.string.settings_holds_update
        Setting.TEST_VERSIONS -> Res.string.settings_holds_test_versions
        Setting.EXPORT_CHANNELS -> Res.string.settings_holds_exports
        else -> null
    }

/** How many of its settings a section names under its name: a line of a phone holds no more. */
private const val NAMED = 3
