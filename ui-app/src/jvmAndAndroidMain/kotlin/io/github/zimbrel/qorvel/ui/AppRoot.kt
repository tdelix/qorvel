package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.RenameProposal
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.tv.organize.SameList
import io.github.zimbrel.qorvel.tv.sources.KeptSources
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.ui.groups.GroupsPages
import io.github.zimbrel.qorvel.ui.keys.KeysPage
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.profiles.PinSheet
import io.github.zimbrel.qorvel.ui.profiles.ProfileChanges
import io.github.zimbrel.qorvel.ui.profiles.ProfilesScreen
import io.github.zimbrel.qorvel.ui.reminders.ReminderSource
import io.github.zimbrel.qorvel.ui.reminders.RemindersPage
import io.github.zimbrel.qorvel.ui.renames.RenamesPage
import io.github.zimbrel.qorvel.ui.same.SameChannelsPage
import io.github.zimbrel.qorvel.ui.settings.AudioPage
import io.github.zimbrel.qorvel.ui.settings.ChannelExport
import io.github.zimbrel.qorvel.ui.settings.CrashReportExport
import io.github.zimbrel.qorvel.ui.settings.ColorsPage
import io.github.zimbrel.qorvel.ui.settings.HelpPage
import io.github.zimbrel.qorvel.ui.settings.IdleStopPage
import io.github.zimbrel.qorvel.ui.settings.OwnSettingsPage
import io.github.zimbrel.qorvel.ui.settings.StartScreenPage
import io.github.zimbrel.qorvel.ui.settings.InputHelp
import io.github.zimbrel.qorvel.ui.settings.InterfacePage
import io.github.zimbrel.qorvel.ui.settings.InterfaceSettings
import io.github.zimbrel.qorvel.ui.settings.LanguagePage
import io.github.zimbrel.qorvel.ui.settings.LevelPage
import io.github.zimbrel.qorvel.ui.settings.OfferedLanguage
import io.github.zimbrel.qorvel.ui.settings.RenderingSettings
import io.github.zimbrel.qorvel.ui.settings.SectionPage
import io.github.zimbrel.qorvel.ui.settings.Setting
import io.github.zimbrel.qorvel.ui.settings.SettingsHome
import io.github.zimbrel.qorvel.ui.settings.SettingsOffers
import io.github.zimbrel.qorvel.ui.settings.SettingsSection
import io.github.zimbrel.qorvel.ui.settings.SubtitlesPage
import io.github.zimbrel.qorvel.ui.settings.UpdateSettings
import io.github.zimbrel.qorvel.ui.settings.page
import io.github.zimbrel.qorvel.ui.settings.shownSettings
import io.github.zimbrel.qorvel.ui.vault.TwinsPage
import io.github.zimbrel.qorvel.ui.vault.VaultPage
import kotlinx.coroutines.flow.flowOf

/** Where the app is: what shows in the window. A page is that of a section, or that of one [setting] of it. */
internal enum class AppPage(val setting: Setting? = null) {
    HOME, PLAYBACK, ORGANISE, CHANNELS, APPEARANCE, BUTTONS, PEOPLE, APPLICATION,
    SUBTITLES(Setting.SUBTITLES), AUDIO(Setting.AUDIO), IDLE_STOP(Setting.IDLE_STOP), START(Setting.START_SCREEN), HIDDEN(Setting.HIDDEN_ITEMS), GROUPS(Setting.GROUPS), GAPS(Setting.NO_GUIDE), SAME(Setting.SAME_CHANNELS), REMINDERS(Setting.REMINDERS), RENAMES(Setting.RENAMES), COLORS(Setting.COLORS), LANGUAGE(Setting.LANGUAGE),
    INTERFACE(Setting.INTERFACE), LEVEL(Setting.EFFECTS), PROFILES(Setting.PROFILES), SOURCES(Setting.SOURCES), VAULT(Setting.VAULT), OWN_SETTINGS(Setting.OWN_SETTINGS), FORM, TWINS,
}

/** The page Back goes to from this one. */
private val AppPage.parent: AppPage
    get() = if (this == AppPage.FORM || this == AppPage.TWINS) AppPage.SOURCES else setting?.let { SettingsSection.of(it).page } ?: AppPage.HOME

/** From a child's profile, it asks for the PIN. */
private val AppPage.isPinned get() = this == AppPage.SOURCES || this == AppPage.TWINS || this == AppPage.VAULT

/** What is known of the sources and the guides: not yet, not readable, or read. */
private sealed interface Kept {
    data object Reading : Kept
    data object Unreadable : Kept
    class Read(val kept: KeptSources) : Kept
}

/**
 * The settings of the phone, the tablet and the desktop app: their sections, then the page chosen, side by side where the window is wide enough.
 * They are there before any source, and offer to add one. A setting the app has not is not there, nor a section without any:
 *
 * @param editing how the list is changed, null where the app shows none.
 * @param playback how the app plays, null where it does not.
 * @param languages those the texts are written in, to choose from.
 * @param export hands the list of the channels over to another app.
 * @param rendering the level the device is used at, null where the app has no choice of it.
 * @param startOnAppearance whether it opens on how the screens look.
 * @param startOnProfiles whether it opens on the profiles.
 * @param who whether the app asks who watches as it opens, null where it never does.
 * @param interfaces the interface of the device, null where the app has one alone.
 * @param updates the in-app update, null where there is none.
 * @param help whether it tells what a finger does, or the keys and the mouse; null where neither.
 * @param startOnHelp whether it opens on that.
 * @param startOnTwins whether it opens on what the household has twice.
 * @param crashes hands the reports of the crashes over, as the viewer asks; null where none is kept.
 *
 * From a child's profile, the sources, the form and the vault ask for its PIN, which counts until the settings or the app are left.
 */
@Composable
fun AppRoot(
    data: AppData, modifier: Modifier = Modifier, startOnForm: Boolean = false, editing: ListEditing? = null, playback: PlaybackSettings? = null,
    offersProfiles: Boolean = false, languages: List<OfferedLanguage> = emptyList(), export: ChannelExport? = null, rendering: RenderingSettings? = null, startOnAppearance: Boolean = false, interfaces: InterfaceSettings? = null,
    startOnProfiles: Boolean = false, who: WhoSettings? = null, updates: UpdateSettings? = null, help: InputHelp? = null, startOnHelp: Boolean = false, startOnTwins: Boolean = false,
    crashes: CrashReportExport? = null,
) = AppRootAt(data, modifier, if (startOnTwins) AppPage.TWINS else if (startOnHelp) AppPage.BUTTONS else if (startOnForm) AppPage.FORM else if (startOnProfiles) AppPage.PROFILES else if (startOnAppearance) AppPage.APPEARANCE else AppPage.HOME, editing, playback, offersProfiles, languages, export, rendering, interfaces, who, updates, help, crashes)

/** [AppRoot] opened on the page [first], for the tests of what comes after a touch. */
@Composable
internal fun AppRootAt(
    data: AppData, modifier: Modifier, first: AppPage, editing: ListEditing? = null, playback: PlaybackSettings? = null,
    offersProfiles: Boolean = false, languages: List<OfferedLanguage> = emptyList(), export: ChannelExport? = null, rendering: RenderingSettings? = null, interfaces: InterfaceSettings? = null, who: WhoSettings? = null,
    updates: UpdateSettings? = null, help: InputHelp? = null, crashes: CrashReportExport? = null,
) {
    var page by remember { mutableStateOf(first) }
    // Bumped to read again what could not be read.
    var attempt by remember { mutableIntStateOf(0) }
    val kept by produceState<Kept>(Kept.Reading, data, attempt) {
        value = Kept.Reading
        data.sourceManager.kept.collect { value = it?.let(Kept::Read) ?: Kept.Unreadable }
    }
    val gaps = remember(data) { GuideGapsSource(data) }
    val flow = data.sourceFlow
    val viewer = data.viewers.current.collectAsState().value
    val profile = viewer?.profile
    var pass by remember(profile?.id) { mutableStateOf<PinPass?>(null) }
    // What the PIN is asked for, over the ways that need none.
    var opens by remember { mutableStateOf<AppPage?>(null) }
    val child = profile?.takeIf { it.isChild && pass == null }
    val pin = remember(profile?.id) { profile?.let { data.viewers.pin(it.id) } }
    // Whoever comes back may be the child.
    OnDeparture {
        pass = null
        opens = null
        if (page.isPinned && profile?.isChild == true) page = AppPage.PEOPLE
    }

    val isWide = rememberWindowSizeClass().width == WidthClass.EXPANDED
    val isEmpty = (kept as? Kept.Read)?.kept?.sources?.isEmpty() == true
    val steps = LocalBackSteps.current
    val open = { to: AppPage ->
        val go = { if (to.isPinned && child != null) opens = to else page = to }
        // Beside the page, the sections are another way out of it than Back.
        steps?.leave(go) ?: go()
    }
    val name = profile?.let { profileDisplayName(it.name) }
    val offers = remember(editing, playback, offersProfiles, languages, export, rendering, interfaces, who, updates, help, crashes) {
        SettingsOffers(editing, playback, offersProfiles, languages, export, rendering, interfaces, who, updates, help, crashes)
    }
    // Beside the sections there is always a page: the first one, or the sources as long as there is none.
    val shown = when {
        page.isPinned && child != null -> AppPage.PEOPLE
        page != AppPage.HOME || !isWide -> page
        isEmpty && child == null -> AppPage.SOURCES
        else -> if (playback != null) AppPage.PLAYBACK else AppPage.ORGANISE
    }
    // Looked for among all the channels: where it is told alone, and none is left of the profile before.
    val showsSame = shown == AppPage.ORGANISE || shown == AppPage.SAME
    val same by produceState<SameList?>(null, editing, showsSame) { if (showsSame && editing != null) editing.same.collect { value = it } else value = null }
    val showsRenames = shown == AppPage.ORGANISE || shown == AppPage.RENAMES
    val renames by produceState<List<RenameProposal>?>(null, data, showsRenames) { if (showsRenames) data.renames().collect { value = it } else value = null }
    val settings = shownSettings(data, offers, profile, pin, gaps, same, renames, shown, open)
    // Nothing is listed yet for a form left before the first source.
    val back = { page = if (shown == AppPage.FORM && isEmpty) AppPage.HOME else shown.parent }
    // What stands beside the sections without a touch, or with one on them, has nothing to go back to.
    val close = back.takeUnless { page == AppPage.HOME || isWide && shown.parent == AppPage.HOME }
    BackStep(close != null, back)
    if (child != null && pin != null && (page == AppPage.FORM || opens != null)) PinSheet(
        pin,
        onRight = {
            if (opens != null || page == AppPage.FORM) pass = it
            opens?.let { to -> page = to }
            opens = null
        },
        onCancel = { if (page == AppPage.FORM) page = AppPage.HOME; opens = null },
    )

    val content = @Composable {
        when (shown) {
            AppPage.HOME -> SettingsHome(settings.sections, open, Modifier.fillMaxSize(), onAdd = { flow.edit(); page = AppPage.FORM }.takeIf { isEmpty })
            AppPage.PLAYBACK, AppPage.ORGANISE, AppPage.CHANNELS, AppPage.APPEARANCE, AppPage.PEOPLE, AppPage.APPLICATION ->
                settings.sections.firstOrNull { it.section.page == shown }?.let { SectionPage(it, name, close, settings.isNotMade, settings.said) }
            // It has the help alone: a line that leads there would be one touch more.
            AppPage.BUTTONS -> if (help == InputHelp.KEYS) KeysPage(close) else HelpPage(close)
            AppPage.SUBTITLES -> SubtitlesPage(profile?.subtitleLanguages, name, data::chooseSubtitles, back)
            AppPage.AUDIO -> AudioPage(profile?.audioLanguages?.firstOrNull(), name, data::chooseAudio, back)
            AppPage.IDLE_STOP -> playback?.let { IdleStopPage(it, name, back) }
            AppPage.START -> playback?.let { StartScreenPage(it, name, back) }
            AppPage.HIDDEN -> editing?.let { key(it) { HiddenItems(it.hidden.collectAsState(null).value, it, onClose = back) } }
            AppPage.GROUPS -> editing?.let { key(it) { GroupsPages(remember(data) { data.groupLists() }.collectAsState(null).value, data.groupsSource, it, onClose = back) } }
            AppPage.GAPS -> GuideGapsScreen(gaps, onClose = back, pass = pass, pin = pin)
            AppPage.SAME -> editing?.let { key(it) { SameChannelsPage(same, it, onClose = back) } }
            AppPage.RENAMES -> editing?.let { key(it) { RenamesPage(renames, it, onClose = back) } }
            AppPage.REMINDERS -> RemindersPage(LocalViewerLocale.current.language.let { remember(data, it) { ReminderSource(data, it) } }, { data.listOfAll(ListGrouping.PROVIDER) }, onClose = back)
            AppPage.COLORS -> ColorsPage(ChosenColors.of(profile?.accent, profile?.background), name, data.viewers::changeColors, back)
            AppPage.LANGUAGE -> LanguagePage(languages, profile?.uiLanguage, name, data::chooseLanguage, back)
            AppPage.INTERFACE -> interfaces?.let { InterfacePage(it, name, back) }
            AppPage.LEVEL -> rendering?.let { LevelPage(it, name, back) }
            AppPage.PROFILES -> viewer?.let { now -> ProfilesScreen(now, data.viewers.source, remember(data) { ProfileChanges(data.viewers) }, back) }
            AppPage.SOURCES -> Sources(kept, close, onRetry = { attempt++ }, onAdd = { flow.edit(); page = AppPage.FORM }) {
                val hasTwins by remember(data) { data.twins?.areThere ?: flowOf(false) }.collectAsState(false)
                SourcesScreen(data.sourceManager, flow, onForm = { page = AppPage.FORM }, pass = pass, onClose = close, onTwins = { page = AppPage.TWINS }.takeIf { hasTwins })
            }
            AppPage.TWINS -> data.twins?.let { TwinsPage(it, pass, onLocked = { page = AppPage.PEOPLE }, onClose = back) }
            AppPage.VAULT -> data.household?.let { household ->
                // Asked again as a vault is about to be made: the pass is gone once the app is left.
                VaultPage(household, isAllowed = { data.viewers.current.value?.profile?.let { !it.isChild || it.id == pass?.profileId } == true }, isChild = profile?.isChild == true, back, profile?.id, data.viewers::pinToEnterVault)
            }
            AppPage.OWN_SETTINGS -> OwnSettingsPage(settings.areOwn.orEmpty(), name, data::setOwn, back)
            AppPage.FORM -> if (child == null) Column(Modifier.fillMaxSize()) {
                BackLine(back)
                SourceFlowScreen(flow, onSeeChannels = back, Modifier.weight(1f))
            }
        }
    }
    if (!isWide) return Box(modifier.fillMaxSize()) { content() }
    Row(modifier.fillMaxSize()) {
        // Its lines are as wide as they are with the texts of the device.
        SettingsHome(
            settings.sections, open, Modifier.width(MENU_WIDTH * LocalDensity.current.fontScale.coerceIn(1f, 1.4f)).fillMaxHeight(),
            selected = generateSequence(shown) { it.parent.takeIf { up -> up != AppPage.HOME } }.last(),
        )
        Box(Modifier.width(1.dp).fillMaxHeight().background(CadranColors.Hairline))
        // Not a page, then another one, while it is not known whether there is a source.
        Box(Modifier.weight(1f).fillMaxHeight()) { if (page == AppPage.HOME && kept == Kept.Reading) PreparingScreen() else content() }
    }
}

/** The sources, or what stands in their place. */
@Composable
private fun Sources(kept: Kept, onClose: (() -> Unit)?, onRetry: () -> Unit, onAdd: () -> Unit, read: @Composable () -> Unit) {
    if (kept is Kept.Read && kept.kept.sources.isNotEmpty()) return read()
    Column(Modifier.fillMaxSize()) {
        onClose?.let { BackLine(it) }
        when (kept) {
            Kept.Reading -> PreparingScreen(Modifier.weight(1f))
            Kept.Unreadable -> UpdateFailedScreen(onRetry, Modifier.weight(1f))
            is Kept.Read -> NoSourceScreen(onAdd, Modifier.weight(1f))
        }
    }
}

@Composable
private fun BackLine(onBack: () -> Unit) {
    Box(Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.CenterStart) {
        BackLabel()
    }
}

private val MENU_WIDTH = 280.dp
