package io.github.zimbrel.qorvel.tv.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.SetAsideCopy
import io.github.zimbrel.qorvel.core.db.ShownReminder
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.IdleStopStore
import io.github.zimbrel.qorvel.core.device.InterfaceSetting
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.core.device.ScreenMarginStore
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.core.remote.RemoteStore
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.gesture_help_keys
import io.github.zimbrel.qorvel.resources.hidden_items_help
import io.github.zimbrel.qorvel.resources.own_settings_kept
import io.github.zimbrel.qorvel.resources.own_settings_shared_again
import io.github.zimbrel.qorvel.resources.profiles_failed
import io.github.zimbrel.qorvel.resources.settings_clear_recent_ask
import io.github.zimbrel.qorvel.resources.settings_clear_recent_ask_message
import io.github.zimbrel.qorvel.resources.settings_clear_recent_confirm
import io.github.zimbrel.qorvel.resources.settings_clear_recent_done
import io.github.zimbrel.qorvel.resources.settings_colors_help
import io.github.zimbrel.qorvel.resources.settings_copy_ask
import io.github.zimbrel.qorvel.resources.settings_copy_ask_message
import io.github.zimbrel.qorvel.resources.settings_copy_delete
import io.github.zimbrel.qorvel.resources.settings_copy_deleted
import io.github.zimbrel.qorvel.resources.settings_copy_size
import io.github.zimbrel.qorvel.resources.settings_double_press
import io.github.zimbrel.qorvel.resources.settings_double_press_value
import io.github.zimbrel.qorvel.resources.settings_help
import io.github.zimbrel.qorvel.resources.settings_help_sections
import io.github.zimbrel.qorvel.resources.settings_idle_stop
import io.github.zimbrel.qorvel.resources.settings_idle_stop_hours
import io.github.zimbrel.qorvel.resources.settings_interface
import io.github.zimbrel.qorvel.resources.settings_interface_about
import io.github.zimbrel.qorvel.resources.settings_interface_automatic_about
import io.github.zimbrel.qorvel.resources.settings_language_device
import io.github.zimbrel.qorvel.resources.settings_language_device_now
import io.github.zimbrel.qorvel.resources.settings_level_automatic
import io.github.zimbrel.qorvel.resources.settings_level_automatic_about
import io.github.zimbrel.qorvel.resources.settings_level_automatic_now
import io.github.zimbrel.qorvel.resources.settings_level_light
import io.github.zimbrel.qorvel.resources.settings_level_light_about
import io.github.zimbrel.qorvel.resources.settings_level_rich
import io.github.zimbrel.qorvel.resources.settings_level_rich_about
import io.github.zimbrel.qorvel.resources.settings_level_standard
import io.github.zimbrel.qorvel.resources.settings_margin
import io.github.zimbrel.qorvel.resources.settings_margin_help
import io.github.zimbrel.qorvel.resources.settings_numbers_hidden
import io.github.zimbrel.qorvel.resources.settings_numbers_shown
import io.github.zimbrel.qorvel.resources.settings_off
import io.github.zimbrel.qorvel.resources.settings_on
import io.github.zimbrel.qorvel.resources.settings_ranking
import io.github.zimbrel.qorvel.resources.settings_remote_help
import io.github.zimbrel.qorvel.resources.settings_remote_help_pick
import io.github.zimbrel.qorvel.resources.settings_remote_reset_ask
import io.github.zimbrel.qorvel.resources.settings_remote_reset_ask_message
import io.github.zimbrel.qorvel.resources.settings_remote_reset_confirm
import io.github.zimbrel.qorvel.resources.settings_remote_reset_done
import io.github.zimbrel.qorvel.resources.settings_start_screen
import io.github.zimbrel.qorvel.resources.settings_start_screen_about
import io.github.zimbrel.qorvel.resources.settings_to_review
import io.github.zimbrel.qorvel.resources.settings_update_busy
import io.github.zimbrel.qorvel.resources.settings_update_failed
import io.github.zimbrel.qorvel.resources.settings_update_installed
import io.github.zimbrel.qorvel.resources.settings_update_latest
import io.github.zimbrel.qorvel.resources.settings_update_no_answer
import io.github.zimbrel.qorvel.resources.settings_update_searching
import io.github.zimbrel.qorvel.resources.settings_update_up_to_date
import io.github.zimbrel.qorvel.resources.start_screen_guide
import io.github.zimbrel.qorvel.resources.start_screen_last_channel
import io.github.zimbrel.qorvel.resources.start_screen_list
import io.github.zimbrel.qorvel.resources.start_screen_where_i_was
import io.github.zimbrel.qorvel.tv.channels.Brand
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.channels.rankingName
import io.github.zimbrel.qorvel.tv.groups.GroupsScreen
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.live.backgroundAround
import io.github.zimbrel.qorvel.tv.movies.isShownNoMovie
import io.github.zimbrel.qorvel.tv.organize.OrganizeMode
import io.github.zimbrel.qorvel.tv.organize.SameList
import io.github.zimbrel.qorvel.tv.organize.help
import io.github.zimbrel.qorvel.tv.organize.rememberSameList
import io.github.zimbrel.qorvel.tv.organize.shown
import io.github.zimbrel.qorvel.tv.profiles.PinDialog
import io.github.zimbrel.qorvel.tv.remote.RemoteControls
import io.github.zimbrel.qorvel.tv.tests.testEntries
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.LINES_TOP
import io.github.zimbrel.qorvel.tv.ui.LineColumn
import io.github.zimbrel.qorvel.tv.ui.LocalMarginTrial
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.ScreenLine
import io.github.zimbrel.qorvel.tv.ui.TitleAboveLines
import io.github.zimbrel.qorvel.tv.ui.WithBandText
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.helpWithArrows
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.language.LocaleFormats
import io.github.zimbrel.qorvel.tv.ui.language.OFFERED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.language.languageName
import io.github.zimbrel.qorvel.tv.ui.language.offeredLanguage
import io.github.zimbrel.qorvel.tv.ui.rememberStepBack
import io.github.zimbrel.qorvel.tv.ui.sentences
import io.github.zimbrel.qorvel.tv.ui.text.megabytes
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.helpText
import io.github.zimbrel.qorvel.tv.update.UpdateSearch
import io.github.zimbrel.qorvel.tv.vault.ClosesAsTheAppIsLeft
import io.github.zimbrel.qorvel.tv.vault.VaultHost
import io.github.zimbrel.qorvel.ui.settings.Setting
import io.github.zimbrel.qorvel.ui.settings.SettingsSection
import io.github.zimbrel.qorvel.ui.settings.about
import io.github.zimbrel.qorvel.ui.settings.interfaceInUse
import io.github.zimbrel.qorvel.ui.settings.text
import io.github.zimbrel.qorvel.ui.settings.title
import kotlin.math.abs
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** One setting as it is now: its [value], what it does where that is not the text it always has, and what OK on it does. */
private class Entry(val setting: Setting, val value: String? = null, val about: String? = null, val onOpen: () -> Unit)

/** What is over the settings. */
private sealed interface Over {
    /** Takes the place of the entries. */
    enum class Panel : Over { HIDDEN_ITEMS, REMINDERS, GUIDE_GAPS, RENAMES, SAME_CHANNELS, OWN_SETTINGS }
    data object DeletingCopy : Over
    data object ChoosingInterface : Over
    data object ChoosingLanguage : Over
    data object ChoosingLevel : Over
    data object ChoosingMargin : Over
    data object ChoosingAudio : Over
    data object ChoosingSubtitles : Over
    data object ChoosingIdleStop : Over
    data object ChoosingStart : Over
    data object ChoosingRanking : Over
    data object ChoosingColors : Over
    data object SettingButtons : Over
    data object Groups : Over
    data object GestureHelp : Over

    /** [pass]: the PIN that a child's profile gave to get there. */
    class Vault(val pass: PinPass?) : Over

    data object ChoosingDoublePress : Over
    data object ResettingRemote : Over
    data object ClearingRecent : Over

    /** [change] waits for the PIN of the child's profile, over the table of the buttons if [isOnButtons]. */
    class Unlocking(val isOnButtons: Boolean, val change: (PinPass) -> Unit) : Over
}

private val Over.Unlocking.under: Over? get() = Over.SettingButtons.takeIf { isOnButtons }

/**
 * The settings on the whole screen: their sections ([SettingsSection]), the entries of the one the remote is on or came from, then what the entry under
 * the remote does, under the picture. The sections go round as the main menu does. The keys are those of any screen of Android, which no mapping changes.
 *
 * Back goes up one level: from what covers an entry to that entry, from there to its section, then out by [onTop]. Left does the same from
 * the entries on.
 *
 * What holds for the whole device asks a child's profile for its PIN, each time.
 *
 * @param inset where the channel that plays on under it has its picture: nothing is painted there.
 * @param onTop Back, or Left, from the sections: nothing of the settings is above them.
 * @param hasRemote false while what is above the settings has the keys: they only show.
 * @param profile the name of the one in use.
 * @param onProfiles opens the profiles over the settings.
 * @param lists the channels of the profile, null when they are not known.
 * @param ranking how the list and the guide group them; [onRanking], another way was chosen here; [onRankingShared], on another device.
 * @param isChild the profile is a child's: its PIN is asked for, then given to [onSources].
 * @param onSources opens the sources and the guides in the place of the settings.
 * @param isBackFromSources the remote starts there, as it left them.
 */
@Composable
fun SettingsScreen(
    source: SettingsSource,
    level: RenderLevel,
    onTop: () -> Unit,
    profile: String,
    onProfiles: () -> Unit,
    isChild: Boolean,
    onSources: (PinPass?) -> Unit,
    modifier: Modifier = Modifier,
    isBackFromSources: Boolean = false,
    lists: ChannelLists? = null,
    ranking: ChannelRanking = ChannelRanking.COUNTRY,
    onRanking: (ChannelRanking) -> Unit = {},
    onRankingShared: (ChannelRanking) -> Unit = {},
    inset: LiveInset? = null,
    hasRemote: Boolean = true,
) {
    val channels = lists?.channels.orEmpty()
    val hidden by source.organizer.hidden.collectAsState(null)
    val language = offeredLanguage(source.language.collectAsState().value)
    val rendering by source.rendering.collectAsState(null)
    val interfaces = source.interfaces?.setting?.collectAsState()?.value
    val colors by source.colors.collectAsState()
    val margin by source.margin.collectAsState()
    val idleStop by source.idleStop.collectAsState()
    val startScreen by source.startScreen.collectAsState()
    val asksWho by source.asksWho.collectAsState(null)
    val remote by source.remote.collectAsState()
    var tableMode by remember { mutableStateOf(TableMode.GRID) }
    val tag = LocalConfiguration.current.locales[0].toLanguageTag()
    val reminders by produceState<List<ShownReminder>?>(null, source, tag) { source.reminders.all(tag).collect { value = it } }
    val allGaps by source.guideGaps.collectAsState(null)
    val gaps = remember(allGaps, channels) { allGaps?.within(channels) }
    val renames by source.renames.collectAsState(null)
    val ownSettings by source.ownSettings.collectAsState(null)
    // Null with a single source: nothing of it shows then. Looked for where it is told alone.
    var isListOpen by remember { mutableStateOf(false) }
    val sameList by rememberSameList(source.organizer, channels, isSearching = isListOpen)
    var takesTestVersions by remember(source) { mutableStateOf<Boolean?>(null) }
    var groupsVariants by remember(source) { mutableStateOf<Boolean?>(null) }
    var simplifiesNames by remember(source) { mutableStateOf<Boolean?>(null) }
    var showsNumbers by remember(source) { mutableStateOf<Boolean?>(null) }
    var copy by remember(source) { mutableStateOf<SetAsideCopy?>(null) }
    // Said until the settings close; nothing while the user answers an offer.
    var isSearching by remember(source) { mutableStateOf(false) }
    var searched by remember(source) { mutableStateOf<UpdateSearch?>(null) }
    val rankingNow by rememberUpdatedState(ranking)
    val takeRanking by rememberUpdatedState(onRankingShared)
    LaunchedEffect(source) {
        launch { copy = source.damagedCopy() }
        source.changes.collect {
            coroutineScope {
                launch { takesTestVersions = source.takesTestVersions() }
                launch { groupsVariants = source.groupsVariants() }
                launch { simplifiesNames = source.simplifiesNames() }
                launch { showsNumbers = source.showsNumbers() }
                launch { source.ranking()?.takeIf { it != rankingNow }?.let { takeRanking(it) } }
            }
        }
    }
    var over by remember { mutableStateOf<Over?>(null) }
    // Those of the hidden items, over the settings.
    var hiddenKeys by remember(over == Over.Panel.HIDDEN_ITEMS) { mutableStateOf(OrganizeMode.HiddenItems()) }
    // Whoever comes back to the app may be the child: no PIN is left in its field, nor what it was asked for.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { (over as? Over.Unlocking)?.let { over = it.under } }
    val notice = remember { ListNotice() }
    val scope = rememberCoroutineScope()
    fun write(pass: PinPass? = null, change: (PinPass?) -> Deferred<SettingEnd>, onFailed: () -> Unit = {}, onDone: () -> Unit) {
        notice.hide()
        // Asked for here: a screen left at once would never start it.
        val end = change(pass)
        scope.launch {
            when (end.await()) {
                SettingEnd.DONE -> onDone()
                SettingEnd.LOCKED -> over = Over.Unlocking(isOnButtons = over == Over.SettingButtons) { write(it, change, onFailed, onDone) }
                SettingEnd.FAILED -> {
                    notice.show(Said(Res.string.profiles_failed))
                    onFailed()
                }
            }
        }
    }

    val formats = LocalFormats.current
    val on = stringResource(Res.string.settings_on)
    val off = stringResource(Res.string.settings_off)
    val tracks by source.profile.collectAsState()
    // The app writes one at most.
    val audio = tracks?.audioLanguages?.firstOrNull()
    val subtitles = tracks?.subtitleLanguages?.take(1)
    fun onOff(isOn: Boolean?) = when (isOn) { null -> null; true -> on; false -> off }
    val tests = testEntries(source.tests, notice, isFree = { over == null }) { change, onDone -> write(change = change, onDone = onDone) }
    val entries = listOfNotNull(
        Entry(Setting.SUBTITLES, subtitlesInUse(subtitles)) { over = Over.ChoosingSubtitles },
        Entry(Setting.AUDIO, audio?.let { trackLanguageName(it) } ?: stringResource(Res.string.settings_language_device)) { over = Over.ChoosingAudio },
        Entry(Setting.IDLE_STOP, idleStopText(idleStop)) { over = Over.ChoosingIdleStop },
        Entry(Setting.START_SCREEN, stringResource(startScreen.title())) { over = Over.ChoosingStart },
        Entry(Setting.HIDDEN_ITEMS, hidden?.let { formats.number(it.size) }) { over = Over.Panel.HIDDEN_ITEMS },
        Entry(Setting.GROUPS) { if (lists != null) over = Over.Groups },
        Entry(Setting.NO_GUIDE, gaps?.let { formats.number(it.unmatched.size) }) { if (gaps != null) over = Over.Panel.GUIDE_GAPS },
        Entry(Setting.RENAMES, toReview(renames?.size, formats)) { if (renames != null) over = Over.Panel.RENAMES },
        sameList?.let { its -> Entry(Setting.SAME_CHANNELS, toReview(its.asked, formats)) { over = Over.Panel.SAME_CHANNELS } },
        Entry(Setting.CLEAR_RECENT) { over = Over.ClearingRecent },
        Entry(Setting.NUMBERS, showsNumbers?.let { stringResource(if (it) Res.string.settings_numbers_shown else Res.string.settings_numbers_hidden) }) {
            showsNumbers?.let { shown -> write(change = { source.showNumbers(!shown) }) { showsNumbers = !shown } }
        },
        Entry(Setting.RANKING, rankingName(ranking)) { over = Over.ChoosingRanking },
        Entry(Setting.QUALITIES, onOff(groupsVariants)) { groupsVariants?.let { grouped -> write(change = { source.groupVariants(!grouped) }) { groupsVariants = !grouped } } },
        Entry(Setting.SHORT_NAMES, onOff(simplifiesNames)) { simplifiesNames?.let { simple -> write(change = { source.simplifyNames(!simple) }) { simplifiesNames = !simple } } },
        Entry(Setting.REMINDERS, reminders?.let { formats.number(it.size) }) { if (reminders != null) over = Over.Panel.REMINDERS },
        Entry(Setting.COLORS, stringResource(colors.background.title)) { over = Over.ChoosingColors },
        Entry(Setting.LANGUAGE, languageInUse(language)) { over = Over.ChoosingLanguage },
        interfaces?.let { Entry(Setting.INTERFACE, interfaceInUse(it)) { over = Over.ChoosingInterface } },
        // What is in place may not be read yet, as a list is refreshed: OK counts all the same.
        Entry(Setting.EFFECTS, rendering?.let { levelInUse(it, level) }) { over = Over.ChoosingLevel },
        Entry(Setting.MARGIN, formats.percent(margin)) { over = Over.ChoosingMargin },
        Entry(Setting.GESTURE_HELP) { over = Over.GestureHelp },
        Entry(Setting.BUTTONS) { over = Over.SettingButtons },
        Entry(Setting.DOUBLE_PRESS, millis(remote.timing.doubleTapMillis, formats)) { over = Over.ChoosingDoublePress },
        Entry(Setting.RESET_BUTTONS) { over = Over.ResettingRemote },
        Entry(Setting.PROFILES, profile, onOpen = onProfiles),
        Entry(Setting.SOURCES) { if (isChild) over = Over.Unlocking(isOnButtons = false) { onSources(it) } else onSources(null) },
        asksWho?.let { asks -> Entry(Setting.WHO_WATCHES, onOff(asks)) { write(change = { source.askWho(!asks, it) }) {} } },
        source.vault?.let {
            Entry(Setting.VAULT) {
                scope.launch {
                    val isOpen = source.opensVault()
                    if (over == null) over = if (isOpen) Over.Vault(null) else Over.Unlocking(isOnButtons = false) { over = Over.Vault(it) }
                }
            }
        },
        ownSettings?.let { own -> Entry(Setting.OWN_SETTINGS, formats.number(ownLines(own).count { it.isOwn })) { over = Over.Panel.OWN_SETTINGS } },
        Entry(Setting.UPDATE, updateValue(source.version, isSearching, searched), updateAbout(source.version, source.searchUpdate != null, isSearching, searched)) {
            val search = source.searchUpdate
            if (search != null && !isSearching) {
                isSearching = true
                searched = null
                notice.hide()
                // Asked for here: the check goes on whatever becomes of the screen.
                val end = search()
                scope.launch {
                    try {
                        searched = end.await().also { came -> came.said()?.let { notice.show(Said(it)) } }
                    } finally {
                        isSearching = false
                    }
                }
            }
        },
        source.searchUpdate?.let {
            Entry(Setting.TEST_VERSIONS, onOff(takesTestVersions)) { takesTestVersions?.let { takes -> write(change = { source.takeTestVersions(!takes, it) }) { takesTestVersions = !takes } } }
        },
        copy?.let {
            Entry(Setting.DAMAGED_COPY, stringResource(Res.string.settings_copy_size, megabytes(it.bytes)), stringResource(Setting.DAMAGED_COPY.about, formats.date(it.since), megabytes(it.bytes))) {
                over = Over.DeletingCopy
            }
        },
    ).plus(tests.map { Entry(it.setting, it.value, it.about, it.onOpen) }).associateBy { it.setting }
    val sections = SettingsSection.entries.filter { its -> its.settings.any(entries::containsKey) }
    var section by remember { mutableStateOf(if (isBackFromSources) SettingsSection.of(Setting.SOURCES) else sections.first()) }
    LaunchedEffect(section) { isListOpen = section == SettingsSection.of(Setting.SAME_CHANNELS) }
    // The entry the remote is on, null on the sections.
    var onEntry by remember { mutableStateOf(Setting.SOURCES.takeIf { isBackFromSources }) }
    var isLeft by remember { mutableStateOf(false) }
    val sectionFocus = remember { SettingsSection.entries.associateWith { FocusRequester() } }
    val onSection = sectionFocus.getValue(section)
    val onFirstEntry = remember { FocusRequester() }
    // The entry a screen took the place of.
    val onCovered = remember { FocusRequester() }
    // The PIN opened the vault to whoever was there then.
    ClosesAsTheAppIsLeft(source.vault?.folderChoice, isOpenByPin = (over as? Over.Vault)?.pass != null) {
        over = null
        onCovered.requestFocus()
    }
    LaunchedEffect(hasRemote) {
        when {
            !hasRemote -> isLeft = true
            // They are left from their sections alone.
            isLeft || !isBackFromSources -> onSection.requestFocus()
            else -> onCovered.requestFocus()
        }
    }

    // By a screen of its own in the place of the entries, not by a window.
    val isOnButtons = over == Over.SettingButtons || (over as? Over.Unlocking)?.isOnButtons == true
    // So are the sections.
    val isWhole = isOnButtons || over == Over.Groups || over == Over.GestureHelp || over is Over.Vault
    val isCovered = over is Over.Panel || over == Over.ChoosingColors || isWhole
    // One step of the vault goes before the next one has the remote, which would come up on a line under it meanwhile, and be given back to that one.
    // Read as it is asked for: the line has it back at once as the vault closes.
    val isUnderVault = { over is Over.Vault }
    // What covers the entries has its own, which comes first.
    BackHandler { if (onEntry == null) onTop() else onSection.requestFocus() }
    val stepBack = rememberStepBack(onTop)
    Box(modifier.fillMaxSize().backgroundAround(inset).testTag(SETTINGS_TAG)) {
        // What takes the whole screen has no first level beside it.
        if (isWhole) Brand(Modifier.padding(start = 32.dp, top = 22.dp)) else ScreenBand {}
        WithBandText(sections.map { stringResource(it.title) }) {
            LineColumn(Modifier.padding(start = ScreenBand.MARGIN).width(ScreenBand.WIDTH - ScreenBand.MARGIN * 2).alpha(if (isWhole) 0f else 1f).goingRound(section, sections) { sectionFocus.getValue(it).requestFocus() }.onKeyEvent(stepBack::onKey)) {
                sections.forEach { its ->
                    val isShown = its == section
                    ScreenLine(
                        level, isShown, onClick = { onFirstEntry.requestFocus() },
                        Modifier
                            .focusRequester(sectionFocus.getValue(its))
                            .focusProperties { canFocus = !isUnderVault(); end = onFirstEntry }
                            .onFocusChanged {
                                if (it.isFocused) {
                                    section = its
                                    onEntry = null
                                }
                            },
                        title = stringResource(its.title),
                        isInBand = true,
                    )
                }
            }
        }
        // The room the picture leaves, its gap included.
        WithBoundedText {
            // Kept under what covers it: the remote comes back there.
            val beside = Modifier.padding(start = SETTINGS_START).width(settingsWidth(hasInset = true)).alpha(if (isCovered) 0f else 1f)
            TitleAboveLines(stringResource(section.title), beside)
            LineColumn(beside) {
                section.settings.mapNotNull(entries::get).forEachIndexed { index, entry ->
                    val title = stringResource(entry.setting.title)
                    val spoken = sentences(listOf(listOfNotNull(title, entry.value).joinToString(", "), entry.aboutText(), entry.setting.scope.text(profile)))
                    key(entry.setting) {
                        ScreenLine(
                            level, isSelected = false, entry.onOpen,
                            Modifier
                                .then(if (index == 0) Modifier.focusRequester(onFirstEntry) else Modifier)
                                .then(if (entry.setting == onEntry) Modifier.focusRequester(onCovered) else Modifier)
                                .focusProperties { canFocus = !isUnderVault(); start = onSection }
                                .onFocusChanged { if (it.isFocused) onEntry = entry.setting }
                                // What shows beside it is read with it.
                                .semantics { contentDescription = spoken },
                            title, value = entry.value,
                        )
                    }
                }
            }
        }
        if (!isCovered) onEntry?.let(entries::get)?.let { entry ->
            WithBoundedText { SettingAbout(stringResource(entry.setting.title), entry.aboutText(), entry.setting.scope.text(profile), inset, Modifier.align(Alignment.TopEnd)) }
        }
        WithBoundedText { scale ->
            // They say their keys by themselves.
            if (over != Over.Groups && over !is Over.Vault && hasRemote) Text(
                helpWithArrows(
                    when {
                        over == Over.Panel.HIDDEN_ITEMS -> hiddenKeys.shown(hidden.orEmpty()).help()
                        over is Over.Panel -> Res.string.hidden_items_help
                        over == Over.ChoosingColors -> Res.string.settings_colors_help
                        isOnButtons -> if (tableMode == TableMode.PICKING) Res.string.settings_remote_help_pick else Res.string.settings_remote_help
                        over == Over.GestureHelp -> Res.string.gesture_help_keys
                        onEntry == null -> Res.string.settings_help_sections
                        else -> Res.string.settings_help
                    },
                ),
                Modifier.align(Alignment.BottomStart).padding(start = if (isWhole) 31.dp else SETTINGS_START, end = 20.dp, bottom = 6.dp),
                color = CadranColors.TextSecondary, style = helpText(), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val panel = over as? Over.Panel
            val place = Modifier.padding(start = SETTINGS_START, top = LINES_TOP, bottom = 84.dp).widthIn(max = settingsWidth(hasInset = inset != null))
            val close = { over = null; onCovered.requestFocus(); Unit }
            when (panel) {
                null -> Unit
                Over.Panel.HIDDEN_ITEMS -> HiddenItemsSetting(hidden.orEmpty(), mode = { hiddenKeys }, onKeys = { hiddenKeys = it }, source.organizer, level, scale, notice, close, place)
                Over.Panel.REMINDERS -> RemindersSetting(reminders.orEmpty(), channels, source.reminders, level, scale, notice, close, place)
                Over.Panel.GUIDE_GAPS -> gaps?.let { GuideGapsSetting(it, channels, source.guideOffers, source.organizer, level, scale, notice, close, place) }
                Over.Panel.RENAMES -> RenamesSetting(renames.orEmpty(), source.organizer, level, scale, notice, close, place)
                Over.Panel.SAME_CHANNELS -> SameChannelsSetting(sameList ?: SameList(emptyList(), isSearching = true), source.organizer, level, scale, notice, close, place)
                Over.Panel.OWN_SETTINGS -> OwnSettingsSetting(
                    ownLines(ownSettings.orEmpty()),
                    onChange = { line ->
                        write(change = { source.setOwn(line.keys, !line.isOwn) }) {
                            notice.show(Said(if (line.isOwn) Res.string.own_settings_shared_again else Res.string.own_settings_kept) { listOf(stringResource(line.title)) })
                        }
                    },
                    level, scale, notice,
                    // Its entry goes with the last value kept, once there is no vault.
                    onClose = { if (ownSettings == null) { over = null; onSection.requestFocus() } else close() },
                    place,
                )
            }
            if (over == Over.ChoosingColors) {
                ColorsSetting(
                    colors, level, inset,
                    onChoose = { chosen, onFailed, onDone -> write(change = { source.chooseColors(chosen) }, onFailed = onFailed, onDone = onDone) },
                    onClose = { over = null; onCovered.requestFocus() },
                )
            }
            if (over == Over.Groups && lists != null) GroupsScreen(lists, source.groups, source.organizer, level, scale, inset, notice, close)
            if (over == Over.GestureHelp) GestureHelpPanel(remote.mapping, hasMovies = tracks?.isShownNoMovie() == false, scale, inset, close)
            if (isOnButtons) {
                RemoteTable(
                    remote.mapping, level, scale, inset,
                    onSet = { change -> write(change = { source.changeRemote({ it.copy(mapping = change(it.mapping)) }, it) }) {} },
                    onMode = { tableMode = it },
                    onClose = { over = null; onCovered.requestFocus() },
                )
            }
            notice.Content(onGone = {}, Modifier.align(Alignment.BottomCenter).padding(horizontal = 28.dp).padding(bottom = 36.dp))
        }
        // Over all the rest, the picture of what plays included.
        val vault = source.vault
        val opened = over as? Over.Vault
        if (opened != null && vault != null) {
            val close = { over = null; onCovered.requestFocus(); Unit }
            VaultHost(vault, opened.pass, onFailed = { close(); notice.show(Said(Res.string.profiles_failed)) }, onTop = close)
        }
    }
    when (val at = over) {
        null, is Over.Panel, Over.ChoosingColors, Over.SettingButtons, Over.Groups, Over.GestureHelp, is Over.Vault -> Unit
        Over.DeletingCopy -> ConfirmDialog(Res.string.settings_copy_ask, Res.string.settings_copy_ask_message, Res.string.settings_copy_delete, onCancel = { over = null }, onConfirm = {
            over = null
            write(change = source.deleteDamagedCopy) {
                // Its line goes: the remote is not to go with it.
                if (over !is Over.Panel && onEntry == Setting.DAMAGED_COPY) onSection.requestFocus()
                copy = null
                notice.show(Said(Res.string.settings_copy_deleted))
            }
        })
        Over.ChoosingInterface -> interfaces?.let { setting ->
            InterfaceDialog(
                setting,
                onChoose = { wanted ->
                    over = null
                    if (wanted != setting.chosen) write(change = { source.chooseInterface(wanted, it) }) {}
                },
                onCancel = { over = null },
            )
        }
        Over.ChoosingLanguage -> LanguageDialog(
            language,
            onChoose = { tag ->
                over = null
                write(change = { source.chooseLanguage(tag) }) {}
            },
            onCancel = { over = null },
        )
        Over.ChoosingAudio -> AudioDialog(
            audio,
            onChoose = { tag ->
                over = null
                write(change = { source.chooseAudio(tag) }) {}
            },
            onCancel = { over = null },
        )
        Over.ChoosingSubtitles -> SubtitlesDialog(
            subtitles,
            onChoose = { tags ->
                over = null
                write(change = { source.chooseSubtitles(tags) }) {}
            },
            onCancel = { over = null },
        )
        Over.ChoosingIdleStop -> ChoiceDialog(
            stringResource(Res.string.settings_idle_stop),
            (listOf(null) + IdleStopStore.HOURS).map { Choice(it, idleStopText(it)) },
            idleStop,
            onChoose = { hours ->
                over = null
                write(change = { source.chooseIdleStop(hours, it) }) {}
            },
            onCancel = { over = null },
        )
        Over.ChoosingStart -> ChoiceDialog(
            stringResource(Res.string.settings_start_screen),
            StartScreen.entries.map { Choice(it, stringResource(it.title())) },
            startScreen,
            onChoose = { choice ->
                over = null
                write(change = { source.chooseStartScreen(choice, it) }) {}
            },
            onCancel = { over = null },
            help = stringResource(Res.string.settings_start_screen_about),
        )
        Over.ChoosingRanking -> ChoiceDialog(
            stringResource(Res.string.settings_ranking),
            ChannelRanking.entries.map { Choice(it, rankingName(it)) },
            ranking,
            onChoose = { chosen ->
                over = null
                notice.hide()
                onRanking(chosen)
            },
            onCancel = { over = null },
        )
        Over.ChoosingLevel -> LevelDialog(
            rendering,
            onChoose = { setting ->
                over = null
                write(change = { source.chooseRendering(setting, it) }) {}
            },
            onCancel = { over = null },
        )
        Over.ChoosingMargin -> MarginDialog(
            margin,
            // It stays until the margin is the one in use: the screens would go back to the former one for a moment.
            onChoose = { percent -> write(change = { source.chooseMargin(percent, it) }, onFailed = { over = null }) { over = null } },
            onCancel = { over = null },
        )
        Over.ChoosingDoublePress -> ChoiceDialog(
            stringResource(Res.string.settings_double_press),
            DOUBLE_PRESSES.map { Choice(it, millis(it, formats)) },
            // One kept by another version may be between two of them.
            DOUBLE_PRESSES.minBy { abs(it - remote.timing.doubleTapMillis) },
            onChoose = { chosen ->
                over = null
                write(change = { source.changeRemote({ it.copy(timing = it.timing.copy(doubleTapMillis = chosen)) }, it) }) {}
            },
            onCancel = { over = null },
        )
        Over.ResettingRemote -> ConfirmDialog(
            Res.string.settings_remote_reset_ask, Res.string.settings_remote_reset_ask_message, Res.string.settings_remote_reset_confirm,
            onCancel = { over = null },
            onConfirm = {
                over = null
                // Another instance than the one in use, to be stored in the place of one that could not be read.
                write(change = { source.changeRemote({ RemoteControls(RemoteMapping()) }, it) }) { notice.show(Said(Res.string.settings_remote_reset_done)) }
            },
        )
        Over.ClearingRecent -> ConfirmDialog(
            Res.string.settings_clear_recent_ask, Res.string.settings_clear_recent_ask_message, Res.string.settings_clear_recent_confirm,
            onCancel = { over = null },
            onConfirm = {
                over = null
                write(change = { source.clearRecent() }) { notice.show(Said(Res.string.settings_clear_recent_done)) }
            },
        )
        is Over.Unlocking -> PinDialog(
            source.pin,
            // The app may be left while it is looked at.
            onRight = { if (over === at) { over = at.under; at.change(it) } },
            onCancel = { over = at.under },
        )
    }
}

@Composable
private fun LanguageDialog(chosen: String?, onChoose: (String?) -> Unit, onCancel: () -> Unit) = ChoiceDialog(
    stringResource(Setting.LANGUAGE.title),
    listOf(Choice<String?>(null, stringResource(Res.string.settings_language_device))) + OFFERED_LANGUAGES.map { Choice(it, languageName(it)) },
    chosen, onChoose, onCancel,
)

/** The choice, and what it comes to when it is the device's. */
@Composable
private fun languageInUse(chosen: String?): String =
    if (chosen != null) languageName(chosen) else stringResource(Res.string.settings_language_device_now, languageName(LocalConfiguration.current.locales[0].toLanguageTag()))

@Composable
internal fun InterfaceDialog(setting: InterfaceSetting, onChoose: (AppInterface?) -> Unit, onCancel: () -> Unit) = ChoiceDialog(
    stringResource(Res.string.settings_interface),
    listOf(Choice<AppInterface?>(null, stringResource(Res.string.settings_level_automatic), stringResource(Res.string.settings_interface_automatic_about, stringResource(setting.automatic.title)))) +
        AppInterface.entries.map { Choice(it, stringResource(it.title), stringResource(it.about)) },
    setting.chosen, onChoose, onCancel,
    help = stringResource(Res.string.settings_interface_about),
)

@Composable
private fun LevelDialog(chosen: RenderSetting?, onChoose: (RenderSetting) -> Unit, onCancel: () -> Unit) = ChoiceDialog(
    stringResource(Setting.EFFECTS.title),
    RenderSetting.entries.map { setting ->
        Choice(
            setting,
            stringResource(setting.forced?.title ?: Res.string.settings_level_automatic),
            when (setting) {
                RenderSetting.AUTOMATIC -> Res.string.settings_level_automatic_about
                RenderSetting.LIGHT -> Res.string.settings_level_light_about
                RenderSetting.STANDARD -> null
                RenderSetting.RICH -> Res.string.settings_level_rich_about
            }?.let { stringResource(it) },
        )
    },
    chosen, onChoose, onCancel,
)

/** The choice, and what it comes to when QorveL makes it. */
@Composable
private fun levelInUse(setting: RenderSetting, level: RenderLevel): String {
    val forced = setting.forced
    return if (forced != null) stringResource(forced.title) else stringResource(Res.string.settings_level_automatic_now, stringResource(level.title))
}

private val RenderLevel.title: StringResource
    get() = when (this) {
        RenderLevel.LIGHT -> Res.string.settings_level_light
        RenderLevel.STANDARD -> Res.string.settings_level_standard
        RenderLevel.RICH -> Res.string.settings_level_rich
    }

/** The whole screen takes the margin the remote is on, with a frame at its limit, until this is closed. */
@Composable
private fun MarginDialog(chosen: Int, onChoose: (Int) -> Unit, onCancel: () -> Unit) {
    val trial = LocalMarginTrial.current
    DisposableEffect(trial) { onDispose { trial.percent = null } }
    val formats = LocalFormats.current
    ChoiceDialog(
        stringResource(Res.string.settings_margin),
        ScreenMarginStore.RANGE.map { Choice(it, formats.percent(it)) },
        chosen, onChoose, onCancel,
        help = stringResource(Res.string.settings_margin_help),
        onReached = { trial.percent = it },
    )
}

/** The focus starts on giving up. */
@Composable
internal fun ConfirmDialog(title: StringResource, message: StringResource, confirm: StringResource, onCancel: () -> Unit, onConfirm: () -> Unit) = CadranDialog(
    onCancel, Modifier.asking(stringResource(title), stringResource(message)),
) {
    val first = remember { FocusRequester() }
    Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(message), style = MaterialTheme.typography.bodyLarge)
    Button(onCancel, Modifier.focusRequester(first), colors = cadranButtonColors()) { Text(stringResource(Res.string.ask_cancel)) }
    Button(onConfirm, colors = cadranButtonColors()) { Text(stringResource(confirm)) }
    LaunchedEffect(Unit) { first.requestFocus() }
}

/** After how many hours playback stops with nobody at the remote, or that it never does. */
@Composable
private fun idleStopText(hours: Int?): String =
    if (hours == null) stringResource(Res.string.settings_off) else pluralStringResource(Res.plurals.settings_idle_stop_hours, hours, hours)

private fun StartScreen.title(): StringResource = when (this) {
    StartScreen.LIST -> Res.string.start_screen_list
    StartScreen.GUIDE -> Res.string.start_screen_guide
    StartScreen.LAST_CHANNEL -> Res.string.start_screen_last_channel
    StartScreen.WHERE_I_WAS -> Res.string.start_screen_where_i_was
}

@Composable
private fun millis(value: Long, formats: LocaleFormats) = stringResource(Res.string.settings_double_press_value, formats.number(value))

private val DOUBLE_PRESSES = RemoteStore.DOUBLE_PRESS_RANGE.step(100).toList()

internal const val SETTINGS_TAG = "settings"

@Composable
private fun Entry.aboutText(): String = about ?: stringResource(setting.about)

/** How many wait for an answer, null when that is not known. */
@Composable
private fun toReview(count: Int?, formats: LocaleFormats): String? =
    count?.let { if (it == 0) formats.number(0) else stringResource(Res.string.settings_to_review, formats.number(it)) }

/** The version installed, unless the search says more. */
@Composable
private fun updateValue(version: String, isSearching: Boolean, searched: UpdateSearch?): String = when {
    isSearching -> stringResource(Res.string.settings_update_searching)
    searched == UpdateSearch.UP_TO_DATE -> stringResource(Res.string.settings_update_latest)
    else -> version
}

/** What OK does, then what came of it; nothing of it where a store updates the app. */
@Composable
private fun updateAbout(version: String, canSearch: Boolean, isSearching: Boolean, searched: UpdateSearch?): String {
    val end = searched?.said()
    val told = when {
        !canSearch || isSearching -> null
        end != null -> stringResource(end)
        else -> stringResource(Setting.UPDATE.about)
    }
    return sentences(listOfNotNull(told, stringResource(Res.string.settings_update_installed, version)))
}

/** Never an address nor what a server answered; an offer opens its own window. */
private fun UpdateSearch.said(): StringResource? = when (this) {
    UpdateSearch.OFFERED -> null
    UpdateSearch.UP_TO_DATE -> Res.string.settings_update_up_to_date
    UpdateSearch.NO_ANSWER -> Res.string.settings_update_no_answer
    UpdateSearch.FAILED -> Res.string.settings_update_failed
    UpdateSearch.BUSY -> Res.string.settings_update_busy
}

/** Where the settings are, beside the band as the other screens are, and the room they have: up to the picture of what plays, its gap included. */
internal val SETTINGS_START = ScreenBand.WIDTH + ScreenBand.HELP_GAP

internal fun settingsWidth(hasInset: Boolean) = if (hasInset) 416.dp else 481.dp
