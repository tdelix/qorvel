package io.github.zimbrel.qorvel.tv.settings

import io.github.zimbrel.qorvel.core.db.GuideGaps
import io.github.zimbrel.qorvel.core.db.GuideOffer
import io.github.zimbrel.qorvel.core.db.RenameProposal
import io.github.zimbrel.qorvel.core.db.SetAsideCopy
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.InterfaceChoices
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.tv.groups.GroupsSource
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.reminders.ReminderSource
import io.github.zimbrel.qorvel.tv.remote.RemoteControls
import io.github.zimbrel.qorvel.tv.tests.TestTools
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.update.UpdateSearch
import io.github.zimbrel.qorvel.tv.vault.VaultAccess
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

/**
 * What the settings take from the app. Each change goes on whatever becomes of the screen. Those of the device, not of the profile in
 * use, are without effect from a child's profile that does not give its pass.
 */
class SettingsSource(
    /** The hidden items, and how they are shown again. */
    val organizer: ListOrganizer,
    /** The version installed, its name then its code. */
    val version: String,
    /** Looks for an update now; null where a store updates the app, which then offers no test versions either. */
    val searchUpdate: (() -> Deferred<UpdateSearch>)?,
    /** Whether the device is offered the test versions of the app. */
    val takesTestVersions: suspend () -> Boolean,
    val takeTestVersions: (takes: Boolean, pass: PinPass?) -> Deferred<SettingEnd>,
    /** The copy kept of a damaged database, null without one. */
    val damagedCopy: suspend () -> SetAsideCopy?,
    val deleteDamagedCopy: (pass: PinPass?) -> Deferred<SettingEnd>,
    /** Asks for the PIN of the profile in use. */
    val pin: PinSource,
    /** How the render level of the device is chosen, now and each time it changes; null when it cannot be read. */
    val rendering: Flow<RenderSetting?>,
    val chooseRendering: (setting: RenderSetting, pass: PinPass?) -> Deferred<SettingEnd>,
    /** The language of the profile in use (BCP 47), now and each time it changes; null for that of the device. */
    val language: StateFlow<String?>,
    val chooseLanguage: (tag: String?) -> Deferred<SettingEnd>,
    /** The colours of the screens of the profile in use, now and each time they change. */
    val colors: StateFlow<ChosenColors>,
    val chooseColors: (ChosenColors) -> Deferred<SettingEnd>,
    /** The margin of the screens of the device, in percent, now and each time it changes. */
    val margin: StateFlow<Int>,
    val chooseMargin: (percent: Int, pass: PinPass?) -> Deferred<SettingEnd>,
    /** The profile in use, now and each time it changes, for the languages of its tracks. */
    val profile: StateFlow<ViewerProfile?>,
    val chooseAudio: (tag: String?) -> Deferred<SettingEnd>,
    /** None of them when empty, what the device says when null. */
    val chooseSubtitles: (tags: List<String>?) -> Deferred<SettingEnd>,
    /** The remote of the device, now and each time it changes. */
    val remote: StateFlow<RemoteControls>,
    /** Stores what the change makes of the one in use. */
    val changeRemote: (change: (RemoteControls) -> RemoteControls, pass: PinPass?) -> Deferred<SettingEnd>,
    /** The tools of the trial period. */
    val tests: TestTools,
    /** The reminders of the profile in use. */
    val reminders: ReminderSource = ReminderSource.NONE,
    /** The channels without a guide and those given one, now and each time they change. */
    val guideGaps: Flow<GuideGaps> = emptyFlow(),
    /** What a channel of a source can be given. */
    val guideOffers: suspend (sourceId: String) -> List<GuideOffer> = { emptyList() },
    val groups: GroupsSource = GroupsSource.NONE,
    /** What the sources may have renamed, now and each time it changes. */
    val renames: Flow<List<RenameProposal>> = emptyFlow(),
    /** Whether the profile in use shows the qualities of a channel as one line. */
    val groupsVariants: suspend () -> Boolean = { true },
    val groupVariants: (isGrouped: Boolean) -> Deferred<SettingEnd> = { CompletableDeferred(SettingEnd.FAILED) },
    /** Whether the lists of the profile in use show the names without their country prefix nor their quality marks. */
    val simplifiesNames: suspend () -> Boolean = { true },
    val simplifyNames: (isSimplified: Boolean) -> Deferred<SettingEnd> = { CompletableDeferred(SettingEnd.FAILED) },
    /** Whether the screens show the profile in use the numbers of the channels. */
    val showsNumbers: suspend () -> Boolean = { false },
    val showNumbers: (isShown: Boolean) -> Deferred<SettingEnd> = { CompletableDeferred(SettingEnd.FAILED) },
    /** Forgets the channels the profile in use watched; they are its own, so no PIN is asked of a child. */
    val clearRecent: () -> Deferred<SettingEnd> = { CompletableDeferred(SettingEnd.FAILED) },
    /** Whether the device keeps its own value of each setting of the profile in use that may be shared, by key; null while there is no vault to share it in. */
    val ownSettings: Flow<Map<String, Boolean>?> = flowOf(null),
    val setOwn: (keys: Set<String>, isOwn: Boolean) -> Deferred<SettingEnd> = { _, _ -> CompletableDeferred(SettingEnd.FAILED) },
    /** Tells to read again what is only read when it is asked for: now, then each time another device may have changed it. */
    val changes: Flow<Unit> = flowOf(Unit),
    /** How the profile in use ranks its channels. */
    val ranking: suspend () -> ChannelRanking? = { null },
    /** After how many hours of play with nobody at the remote playback stops on the device, now and each time it changes; null for never. */
    val idleStop: StateFlow<Int?> = MutableStateFlow(null),
    val chooseIdleStop: (hours: Int?, pass: PinPass?) -> Deferred<SettingEnd> = { _, _ -> CompletableDeferred(SettingEnd.FAILED) },
    /** What the app opens on at its launch on the device, now and each time it changes. */
    val startScreen: StateFlow<StartScreen> = MutableStateFlow(StartScreen.DEFAULT),
    val chooseStartScreen: (choice: StartScreen, pass: PinPass?) -> Deferred<SettingEnd> = { _, _ -> CompletableDeferred(SettingEnd.FAILED) },
    /** The vault of the household; null as long as the app offers none, and nothing of it shows then. */
    val vault: VaultAccess? = null,
    /** Whether the profile in use opens the vault without its PIN, looked at each time. */
    val opensVault: suspend () -> Boolean = { true },
    /** Whether the app asks who watches, now and each time it changes; null as long as there is nobody to choose from. */
    val asksWho: Flow<Boolean?> = flowOf(null),
    val askWho: (isOn: Boolean, pass: PinPass?) -> Deferred<SettingEnd> = { _, _ -> CompletableDeferred(SettingEnd.FAILED) },
    /** The interface of the device, null where the app has one alone. */
    val interfaces: InterfaceChoices? = null,
    val chooseInterface: (wanted: AppInterface?, pass: PinPass?) -> Deferred<SettingEnd> = { _, _ -> CompletableDeferred(SettingEnd.FAILED) },
)
