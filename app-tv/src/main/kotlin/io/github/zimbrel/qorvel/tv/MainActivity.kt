package io.github.zimbrel.qorvel.tv

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.Menu
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withStarted
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.EndingSubscription
import io.github.zimbrel.qorvel.core.device.Absence
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.mobile.InterfaceScreen
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.profiles_not_changed
import io.github.zimbrel.qorvel.tv.channels.Brand
import io.github.zimbrel.qorvel.tv.device.LevelProposalHost
import io.github.zimbrel.qorvel.tv.device.PreparationGate
import io.github.zimbrel.qorvel.tv.device.inFront
import io.github.zimbrel.qorvel.tv.entry.FirstInterfaceScreen
import io.github.zimbrel.qorvel.tv.entry.KeepInterfaceDialog
import io.github.zimbrel.qorvel.tv.entry.OfferedToAFinger
import io.github.zimbrel.qorvel.tv.live.GivenUpNotice
import io.github.zimbrel.qorvel.tv.live.PassingNotice
import io.github.zimbrel.qorvel.tv.profiles.PinDialog
import io.github.zimbrel.qorvel.tv.profiles.WhoWatchesScreen
import io.github.zimbrel.qorvel.tv.reminders.DueReminders
import io.github.zimbrel.qorvel.tv.reminders.RemindedScreens
import io.github.zimbrel.qorvel.tv.remote.LocalLongBack
import io.github.zimbrel.qorvel.tv.remote.LocalRemoteTouches
import io.github.zimbrel.qorvel.tv.remote.LongBack
import io.github.zimbrel.qorvel.tv.remote.LongBackThrough
import io.github.zimbrel.qorvel.tv.remote.TouchedThrough
import io.github.zimbrel.qorvel.tv.sources.FormRequest
import io.github.zimbrel.qorvel.tv.sources.SourceScreen
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.SourcesScreen
import io.github.zimbrel.qorvel.tv.sources.SubscriptionChecks
import io.github.zimbrel.qorvel.tv.sources.SubscriptionNotice
import io.github.zimbrel.qorvel.tv.sources.UnavailableScreen
import io.github.zimbrel.qorvel.tv.sources.open
import io.github.zimbrel.qorvel.tv.startup.FirstScreenShown
import io.github.zimbrel.qorvel.tv.startup.LocalStartupCover
import io.github.zimbrel.qorvel.tv.startup.StartupCover
import io.github.zimbrel.qorvel.tv.startup.StartupCoverState
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.WithinScreenMargin
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.update.UpdateDialogs
import io.github.zimbrel.qorvel.tv.update.isUnderWay
import io.github.zimbrel.qorvel.tv.vault.TwinsNotice
import io.github.zimbrel.qorvel.tv.vault.VaultAccess
import io.github.zimbrel.qorvel.tv.vault.ClosesAsTheAppIsLeft
import io.github.zimbrel.qorvel.tv.vault.VaultHost
import io.github.zimbrel.qorvel.tv.vault.rememberTwinsToTell
import io.github.zimbrel.qorvel.ui.InterfaceQuestion
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import io.github.zimbrel.qorvel.mobile.MainActivity as TouchActivity

/**
 * Add a source, pick a channel, play it. Where the app stands with its sources is [AppGraph.sourceFlow]'s,
 * which outlives this activity.
 *
 * Debug builds accept the address of an M3U list as the `m3u` launch extra; release builds ignore it (see
 * [LaunchExtras], one version per build type).
 */
class MainActivity : ComponentActivity(), InterfaceScreen {
    private val app get() = application as QorvelApplication

    /** Asked once the viewer chose to quit: the screens of this activity stop what plays before it ends. */
    private val quit = QuitSignal()

    private var isRestarting = false

    /**
     * The app has no options menu. Where the Menu key reaches the system (a screen that does not use it), an empty panel would open and take
     * the focus from the window, and the next key would go to it. The key is the screens' first, and the table of the remote's. Made here and
     * not in `onCreateOptionsMenu`: `ComponentActivity` answers true for this panel whatever that one says.
     */
    override fun onCreatePanelMenu(featureId: Int, menu: Menu): Boolean =
        if (featureId == Window.FEATURE_OPTIONS_PANEL) false else super.onCreatePanelMenu(featureId, menu)

    override fun onCreate(savedInstanceState: Bundle?) {
        // Before the window is made: it leaves the brand's starting theme for the app's.
        installSplashScreen()
        super.onCreate(savedInstanceState)
        app.openForScreen()
        if (app.opened == null) setContent { FirstInterface() } else openInterface()
    }

    /** In the language of the device and the colours of the app: nothing is open that could tell those of a profile. Back leaves, and nothing is kept. */
    @Composable
    private fun FirstInterface() = InterfaceLanguage(null) {
        OnTheBackground(ChosenColors()) {
            FirstInterfaceScreen { answer ->
                app.openAsTold(answer)
                openInterface()
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) app.tvGraph?.activityStarted()
            }
        }
    }

    private fun openInterface() {
        val graph = app.tvGraph
        if (graph == null) {
            // The icon of the launcher leads here on every device: this one has the interface of a finger. Over before anything is drawn.
            startActivity(Intent(this, TouchActivity::class.java))
            finish()
            return
        }
        if (app.wantsLandscape) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val initialAddress = LaunchExtras.initialAddress(intent::getStringExtra)
        setContent {
            val cover = remember { StartupCoverState {
                    reportFullyDrawn()
                    graph.firstScreenShown()
                } }
            // Outside the margin of the screen, at the place of the starting window's sign.
            Box(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalStartupCover provides cover, LocalQuitSignal provides quit) {
                    OnTheScreen(graph) {
                        // Not under the question: the screens would open a channel.
                        val asked = app.interfaceQuestion?.takeIf { it.isOpen }
                        if (asked == null) PreparationGate(graph.preparation) { QorvelApp(graph, initialAddress) } else AskedInTheLook(graph, asked)
                    }
                }
                // The level is followed only for as long as the dial shows.
                if (cover.isShown) StartupCover(cover, graph.renderLevelInUse.collectAsState(null).value)
            }
        }
    }

    override fun interfaceKept() {
        if (!isRestarting && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) app.tvGraph?.activityStarted()
    }

    override fun restart() {
        val graph = app.tvGraph
        if (isRestarting || graph == null) return
        isRestarting = true
        graph.setInFront(false)
        quit.ask()
        // Nothing is left to touch meanwhile.
        setContent {}
        app.restart(this)
    }

    // Here, not in the screens: a screen torn down never says it went behind.
    override fun onStart() {
        super.onStart()
        if (!isRestarting && app.interfaceQuestion?.isOpen != true) app.tvGraph?.activityStarted()
    }

    override fun onStop() {
        app.tvGraph?.activityStopped()
        super.onStop()
    }
}

/**
 * [content] in the language and the colours of the profile in use, within the margin of this device, its background beyond: a change of
 * them draws it again in place.
 */
@Composable
internal fun OnTheScreen(graph: AppGraph, content: @Composable () -> Unit) {
    val language by graph.language.tag.collectAsState()
    val colors by graph.colors.collectAsState()
    val margin by graph.screenMargin.collectAsState()
    InterfaceLanguage(language) {
        OnTheBackground(colors) { WithinScreenMargin(margin, content) }
    }
}

@Composable
private fun OnTheBackground(colors: ChosenColors, content: @Composable () -> Unit) = QorvelTheme(colors) {
    // tv-material's Surface paints `surface` by default: the screen takes the chosen background.
    Surface(
        modifier = Modifier.fillMaxSize(),
        colors = SurfaceDefaults.colors(
            containerColor = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
        ),
    ) { content() }
}

/** [question] in the language and the colours of the profile in use, waited for a little; without them, in those of the device. */
@Composable
private fun AskedInTheLook(graph: AppGraph, question: InterfaceQuestion) {
    val isKnown by produceState(false, graph) {
        withTimeoutOrNull(LOOK_WITHIN) { graph.profile.filterNotNull().first() }
        value = true
    }
    if (!isKnown) return
    FirstScreenShown()
    KeepInterfaceDialog(question)
}

private val LOOK_WITHIN = 3.seconds

/** Test tags of the screens. */
internal const val ADDRESS_FIELD_TAG = "address"
internal const val PLAYER_TAG = "player"

/**
 * The screens, over [graph].
 *
 * @param isMenuShort shows a short menu in place of the list when the app opens; nothing sets it yet.
 */
@Composable
internal fun QorvelApp(graph: AppGraph, initialAddress: String, isMenuShort: Boolean = false) {
    // Every key that reaches the app, its windows included, tells somebody is there.
    // The activity's own signal, or one for this tree: every screen below, and the question to quit, ask and are asked the same one.
    CompositionLocalProvider(LocalRemoteTouches provides graph.touches, LocalQuitSignal provides currentQuitSignal()) {
        // Opened, not drawn again after a change of the device: before anything below is there.
        rememberSaveable { graph.who.opened(); true }
        // Before the screens hear of the return, for none of them to play on; the window of an update that is under way stays where it was, and the
        // question waits for its end.
        LifecycleStartEffect(graph) {
            graph.who.back(canAsk = graph.updates?.state?.value?.isUnderWay != true)
            onStopOrDispose { graph.who.left() }
        }
        val isUpdating = graph.updates?.state?.collectAsState()?.value?.isUnderWay == true
        LaunchedEffect(graph, isUpdating) { if (!isUpdating) graph.who.askIfDue() }
        OfferedToAFinger(graph) {
            TouchedThrough(LocalActivity.current?.window)
            val isAsked by graph.who.isAsked.collectAsState()
            val data by graph.sourceFlow.state.collectAsState()
            if (isAsked == true) {
                FirstScreenShown()
                WhoWatchesScreen(graph, onQuit = quittingOf(graph))
            } else if (isAsked == false || data is SourceState.Unavailable) {
                // Tried again, the data says so where it said that it does not open: whether to ask is known once it does.
                Screens(graph, initialAddress, isMenuShort)
            }
        }
    }
}

@Composable
private fun Screens(graph: AppGraph, initialAddress: String, isMenuShort: Boolean) {
    val flow = graph.sourceFlow
    val state by flow.state.collectAsState()
    val profile by graph.profile.collectAsState()
    val adults by graph.adults.collectAsState()
    // Told each time the app comes back after a long absence: the screens are made anew then, as for another profile.
    var returns by remember { mutableIntStateOf(0) }
    var isPlaying by remember(state, profile?.id, adults, profile?.ratingCap, returns) { mutableStateOf(false) }
    // It has the whole screen, which nothing else is drawn over.
    var isFullScreen by remember(state, profile?.id, adults, profile?.ratingCap, returns) { mutableStateOf(false) }
    // The app was opened and has not shown yet the screen chosen for it: asked once, for these screens. A form of the sources first, or another
    // profile, is no opening: it is not to come after.
    var start by remember { mutableStateOf<StartRequest?>(StartRequest().also { graph.holdRefreshes() }) }
    // What opens first when the app is launched with no source yet is the form: the first source is no opening of the choice.
    LaunchedEffect(flow) {
        if (flow.state.first { it !is SourceState.Opening } !is SourceState.Watching) {
            start = null
            graph.startChosen()
        }
    }
    LaunchedEffect(state) {
        if (state is SourceState.Editing || state is SourceState.Unavailable) {
            start = null
            graph.startChosen()
        }
    }
    // What changes the profile in use: the screens of the one before are gone meanwhile, and what they end with is its own.
    var next by remember { mutableStateOf<ProfileSwitch?>(null) }
    var failed by remember { mutableStateOf<ProfileSwitch?>(null) }
    // The PIN of the child's profile that opened the sources, until a list shows again or the app is left: the child may be the one who comes back.
    var opened by remember { mutableStateOf<PinPass?>(null) }
    // Where the form to add a source was asked from, then where Back on it leads: the screens it was asked from, taken by the next ones.
    var formFrom by remember { mutableStateOf<WatchPlace?>(null) }
    var backTo by remember { mutableStateOf<WatchPlace?>(null) }
    if (state is SourceState.Watching) {
        SideEffect {
            opened = null
            formFrom = null
            backTo = null
        }
    }
    // Another step ended on a form: whatever led there, it is no way back.
    LaunchedEffect(state) { if (state is SourceState.Editing) backTo = null }
    // Read at the time the app comes back, from when it went behind: nothing runs meanwhile.
    val absence = remember(graph) { Absence(graph.elapsed) }
    val watching by rememberUpdatedState(state is SourceState.Watching && next == null)
    // One that is deleted on another device is left with no word from its screens: where they were is not for the next one.
    val places by rememberUpdatedState(remember(profile?.id) { PlaceKeeper() })
    LaunchedEffect(profile?.id) {
        formFrom = null
        backTo = null
    }
    val update = graph.updates?.state?.collectAsState()?.value
    val updating by rememberUpdatedState(update?.isUnderWay == true)
    val folderChoice = graph.householdVault?.folderChoice
    val lockForm = {
        opened = null
        if (formFrom?.pass != null) formFrom = null
        if (backTo?.pass != null) backTo = null
    }
    // The form stays under the vault while a folder is chosen from there, and goes with it.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (folderChoice?.isLostAtReturn() == true) lockForm() }
    LifecycleStartEffect(graph) {
        // At both ends: a PIN that was being looked at may be found right once the app is left.
        fun lock() {
            if (folderChoice?.isUnderWay != true) lockForm()
            // The screens are made again for it: they open where these were.
            if (watching && graph.adults.value != null) places.hold()
            graph.hideAdults()
        }
        // Away for long, the app opens as it does when it is launched: what played is closed already, and nothing is asked of a provider
        // before the screens that open are known. A form, an import or a database that did not open are left as they are.
        // The window of an update that is under way stays where it was.
        if (absence.isLongAtReturn() && watching && !updating) {
            graph.holdForStart()
            start = StartRequest()
            returns++
        }
        if (start == null) graph.releaseRefreshes()
        lock()
        onStopOrDispose {
            absence.left()
            graph.startChosen()
            // The refreshes are back in front before the screens: what these open on may wait for one of them.
            graph.holdRefreshes()
            lock()
        }
    }
    LaunchedEffect(flow) { flow.start(initialAddress) }
    LaunchedEffect(next) {
        val change = next ?: return@LaunchedEffect
        // The former profile is back, which looks like a press that was lost.
        if (!change.make().await()) failed = change
        next = null
    }
    val changeProfile = { change: ProfileSwitch ->
        start = null
        graph.startChosen()
        places.take()
        isPlaying = false
        isFullScreen = false
        failed = null
        next = change
    }
    LaunchedEffect(graph) { graph.left.collect { changeProfile(ProfileSwitch(Res.string.profiles_not_changed) { graph.useProfile(it.id, it.pass) }) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(graph, lifecycle) { lifecycle.inFront().collect { if (it) graph.refreshLate() } }
    // The live screen plays in front only, under the list too.
    if (isPlaying) LaunchedEffect(graph, lifecycle) { lifecycle.inFront().collectLatest { if (it) graph.whilePlaying() } }

    val reminded = remember { RemindedScreens() }
    var areTwinsAsked by remember(profile?.id) { mutableStateOf(false) }
    // Asked where nothing is left to go up to: on the rail, and on the form when no list is there to go back to. Asked
    // too by a long Back, on live or with nothing playing: what is under the question stays as it was, what plays plays on.
    var quitting by remember { mutableStateOf<QuitAsked?>(null) }
    val isQuitting = quitting != null
    // Under the question, the channel of a reminder would play without the remote.
    LaunchedEffect(reminded.wanted) { if (reminded.wanted != null) quitting = null }
    // Whoever comes back to the app finds it as it was before the question.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { quitting = null }
    // Not while a source is imported: a long Back does nothing then, its release included, where a short one cancels the import.
    val isImporting = (state as? SourceState.Editing)?.progress != null
    val importing by rememberUpdatedState(isImporting)
    // The same all along: every screen reads it.
    val longBack = remember { LongBack(onAsk = { if (!importing) quitting = QuitAsked.BY_LONG_BACK }) }
    LongBackThrough(LocalActivity.current?.window, isEnabled = true, onWatching = { longBack.main = it }) { longBack.press() }
    CompositionLocalProvider(LocalLongBack provides longBack) {
        when (val current = state) {
            SourceState.Opening -> Unit
            is SourceState.Unavailable -> {
                FirstScreenShown()
                UnavailableScreen(current, onRetry = { graph.who.ask(); flow.retry() }, flow::startOver)
            }
            is SourceState.Editing -> {
                FirstScreenShown()
                val child = profile?.takeIf { it.isChild && it.id != opened?.profileId }
                val onBack = {
                    val from = formFrom
                    when {
                        current.form.renewed != null -> flow.back()
                        from != null -> {
                            backTo = from
                            flow.back()
                        }
                        else -> quitting = QuitAsked.BY_BACK
                    }
                }
                // The form comes by itself too, for a source that cannot be read. An import only shows how far it is.
                if (child == null || current.progress != null) Sources(graph, current, opened, onBack) else LockedSources(graph, child.id) { opened = it }
            }
            is SourceState.Watching -> profile?.takeIf { next == null }?.let { viewer ->
                // Made again with or without the adult channels: what plays, the guide and a search may hold one. What plays may be above another cap.
                // Made a child's, the screens leave the movies by themselves: a channel that may still be watched is not to be cut.
                key(current, viewer.id, adults, viewer.ratingCap, returns) {
                    WatchScreens(
                        graph, current, viewer, reminded, onPlaying = { isPlaying = it },
                        // Nothing that a profile hides shows: a child's profile is asked no PIN for it.
                        onQuit = { quitting = QuitAsked.BY_BACK },
                        onForm = { request, pass, place ->
                            opened = pass
                            formFrom = place.takeIf { request == FormRequest.Add }
                            flow.open(request)
                        },
                        onProfile = changeProfile,
                        isMenuShort,
                        back = backTo,
                        onFullScreen = { isFullScreen = it },
                        start = start,
                        onStarted = {
                            start = null
                            graph.startChosen()
                        },
                        places = places,
                        areTwinsAsked = areTwinsAsked,
                        onTwinsOpened = { areTwinsAsked = false },
                    )
                }
            }
        }
    }
    Box(Modifier.fillMaxSize().padding(top = 22.dp), Alignment.TopCenter) {
        GivenUpNotice(graph.aside.givenUp)
        PassingNotice(graph.passing)
        LaunchedEffect(graph, lifecycle) { lifecycle.inFront().collectLatest { if (it) graph.sayDeletedSources() } }
    }
    val quit = quittingOf(graph)
    quitting?.let { asked ->
        QuitDialog(
            onQuit = quit,
            onCancel = { quitting = null },
            isLong = asked == QuitAsked.BY_LONG_BACK,
        )
    }

    // Told over what plays too, before any other window: a reminder or an update waits for it to close.
    var ending by remember { mutableStateOf(emptyList<EndingSubscription>()) }
    SubscriptionChecks(isOnScreen = state is SourceState.Watching && next == null && !isQuitting, isChild = profile?.isChild, read = graph::subscriptionsToTell) { ending = it }
    val twins = graph.householdTwins
    val isAtVault = graph.householdVault?.isOnScreen?.collectAsState()?.value == true
    // For whoever may decide of them, and not over a picture that has the whole screen nor over the words of the vault.
    val mayTell = state is SourceState.Watching && next == null && !isQuitting && start == null && ending.isEmpty() && !isFullScreen && !isAtVault && profile?.isChild == false
    val toldTwins = if (twins == null) null else key(profile?.id) { rememberTwinsToTell(twins, mayTell) }
    val areTwinsTold = toldTwins?.value == true && ending.isEmpty() && next == null
    val isTelling = ending.isNotEmpty() || areTwinsTold
    CompositionLocalProvider(LocalLongBack provides longBack) {
        if (ending.isNotEmpty()) SubscriptionNotice(ending, onShown = { graph.subscriptionsTold() }) { ending = emptyList() }
        if (areTwinsTold) TwinsNotice(onSee = { toldTwins?.value = false; areTwinsAsked = true }) { toldTwins?.value = false }

        profile?.takeIf { next == null && !isTelling }?.let { viewer -> key(viewer.id) { Reminders(graph, viewer.id, state, reminded) } }
        failed?.let { FailureDialog(it.failure) { failed = null } }
        graph.updates?.let { UpdateDialogs(it, playing = isFullScreen, covered = isTelling || isQuitting, starting = start != null, onHeld = graph::holdForOffer) }
        LevelProposalHost(graph, isPlaying = isPlaying || isFullScreen, isCovered = isTelling || isQuitting || next != null)
    }
}

/** What leaves the app, once it was asked for and confirmed. */
@Composable
private fun quittingOf(graph: AppGraph): () -> Unit {
    val activity = LocalActivity.current
    val quitSignal = currentQuitSignal()
    return {
        // Before the activity ends, Android 12 and later included where Back only puts it behind: no request starts from now on,
        // those under way stop, the refreshes too. The process is left alone, its writes end by themselves.
        graph.setInFront(false)
        // The screens stop what plays, in order, before the system says it stops the activity: it may do so seconds later.
        quitSignal.ask()
        activity?.finish()
        // Only where a stream may still be open that nobody could close: the process then ends too, after its writes.
        graph.quitProcess()
    }
}

/** What asked whether to leave the app: the remote starts on the answer that fits it. */
private enum class QuitAsked { BY_BACK, BY_LONG_BACK }

/** What makes another profile the one in use, and what to say when it fails. */
internal class ProfileSwitch(val failure: StringResource, val make: () -> Deferred<Boolean>)

@Composable
private fun FailureDialog(failure: StringResource, onClose: () -> Unit) = CadranDialog(onClose) {
    val focus = remember { FocusRequester() }
    Text(stringResource(failure), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    Button(onClose, Modifier.focusRequester(focus), colors = cadranButtonColors()) { Text(stringResource(Res.string.guide_close)) }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** What the profile [profileId] is to be told of, over its channels or the form of the sources; an import is left alone. */
@Composable
private fun Reminders(graph: AppGraph, profileId: String, state: SourceState, screens: RemindedScreens) {
    val isOnForm = state is SourceState.Editing && state.progress == null
    // A source that did not open gives the form back: its channel is not to play later by itself.
    LaunchedEffect(isOnForm) { if (isOnForm) screens.wanted = null }
    if (!isOnForm && state !is SourceState.Watching) return
    val adults by graph.adults.collectAsState()
    // A list read with the adult channels is not to name one once they are locked.
    key(adults) {
        DueReminders(
            remember(graph, profileId) { graph.reminders(profileId) }, graph.clock, screens,
            readLists = if (isOnForm) ({ graph.channelLists().filterNotNull() }) else null,
            onWatch = {
                screens.wanted = it
                if (isOnForm) graph.sourceFlow.open(it.sourceId)
            },
        )
    }
}

/** The form of the sources, and all that is kept of them over it, with the [pass] of a child's profile. */
@Composable
private fun Sources(graph: AppGraph, state: SourceState.Editing, pass: PinPass?, onBack: () -> Unit) {
    var isManaging by remember { mutableStateOf(false) }
    val manage = { isOpen: Boolean ->
        isManaging = isOpen
        // At once, not as the next frame is drawn: what arrives in between would take the place of the screen that opens.
        graph.sourceFlow.isManaging = isOpen
    }
    DisposableEffect(graph) { onDispose { graph.sourceFlow.isManaging = false } }
    val vault = graph.householdVault
    var isAtVault by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (vault != null && isAtVault && state.progress == null) {
        VaultOverForm(graph, vault, pass) {
            isAtVault = false
            graph.sourceFlow.isManaging = false
            scope.launch {
                // A provider may be asked for its list then: not once the app is left.
                lifecycle.withStarted {}
                graph.sourceFlow.uncovered()
            }
        }
    } else if (isManaging && state.progress == null) {
        SourcesScreen(
            graph.sourceManager, graph.renderLevelInUse.collectAsState(RenderLevel.STANDARD).value,
            onForm = {
                manage(false)
                graph.sourceFlow.open(it)
            },
            onClose = { manage(false) },
            pass = pass,
            more = graph.twins,
        )
    } else {
        // Not during an import: it would open once that ends, over what became of it.
        SourceScreen(
            state, graph.sourceFlow, onManage = { if (state.progress == null) manage(true) },
            onVault = vault?.let {
                {
                    isAtVault = true
                    graph.sourceFlow.isManaging = true
                }
            },
            onBack,
        )
    }
}

/** The [vault], for a device that joins its household before it has any source, opened as from the settings: by whoever may, with the PIN if there is one to give, here or by the form ([pass]). */
@Composable
private fun VaultOverForm(graph: AppGraph, vault: VaultAccess, pass: PinPass?, onClose: () -> Unit) {
    val viewer = graph.profile.collectAsState().value?.id ?: return
    key(viewer) {
        var given by remember { mutableStateOf(pass) }
        var isOpen by remember { mutableStateOf<Boolean?>(null) }
        LaunchedEffect(given) { isOpen = graph.isVaultOpenTo(given) }
        // Whoever comes back to the app may not be the one who gave the PIN, nor the one who was typing it.
        ClosesAsTheAppIsLeft(vault.folderChoice, isOpenByPin = given != null || isOpen == false, onClose)
        when (isOpen) {
            null -> Unit
            true -> Box(Modifier.fillMaxSize()) {
                Brand(Modifier.padding(start = 32.dp, top = 22.dp))
                VaultHost(vault, given, onFailed = onClose, onTop = onClose)
            }
            false -> PinDialog(remember(graph) { graph.pin(viewer) }, onRight = { given = it }, onCancel = onClose)
        }
    }
}

/** The PIN of the child's profile [profileId] over an empty screen: without it, there is only the app to leave. */
@Composable
private fun LockedSources(graph: AppGraph, profileId: String, onOpen: (PinPass) -> Unit) {
    val activity = LocalActivity.current
    // Asked for anew each time the app is left, without what was typed.
    var asked by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { asked++ }
    key(asked) { PinDialog(remember(graph, profileId) { graph.pin(profileId) }, onRight = onOpen, onCancel = { activity?.finish() }) }
}
