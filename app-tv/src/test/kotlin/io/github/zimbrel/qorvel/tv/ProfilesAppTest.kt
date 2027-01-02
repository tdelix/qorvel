package io.github.zimbrel.qorvel.tv

import android.app.Activity
import android.content.Intent
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.channels.LIST_GROUPS_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.rail.RAIL_TAG
import io.github.zimbrel.qorvel.tv.settings.SETTINGS_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.MAC
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** The whole app over a portal of two channels, Delta and Epsilon, with its profiles. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
abstract class ProfilesAppTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private lateinit var activity: ActivityController<ComponentActivity>
    protected lateinit var graph: AppGraph
    protected lateinit var source: String
    protected var isMenuShort = false
    private var receivedAt = 0L

    protected fun show(address: String = "") {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            OnTheScreen(graph) { QorvelApp(graph, address, isMenuShort) }
        }
    }

    /** [channels] in place of the two usual ones, the first one shown being [first]; those [ungrouped] names have no genre. */
    protected fun showPortal(vararg channels: String, first: String = "Delta", ungrouped: Set<String> = emptySet()) {
        app.servePortal()
        if (channels.isNotEmpty()) {
            val rows = channels.mapIndexed { index, name ->
                val genre = if (name in ungrouped) "" else ""","tv_genre_id":"10""""
                """{"id":"${index + 1}","name":"$name","cmd":"ffmpeg http://localhost/ch/${index + 1}_"$genre}"""
            }
            app.answer("/portal.php#get_ordered_list", """{"js":{"total_items":"${rows.size}","max_page_items":14,"data":$rows}}""")
        }
        app.answer("/portal.php#create_link", """{"js":{"cmd":"ffmpeg ${app.address("/play")}"}}""")
        runBlocking {
            val entry = SourceEntry.Stalker(app.address("/portal.php"), MAC, "").resolve()
            source = graph.sources.await().add("Portal", entry.addresses.single(), entry.secrets).also { graph.importer.await().import(it) }
        }
        show()
        when {
            isMenuShort -> Unit
            first.isNotEmpty() -> awaitCursor(first)
            else -> await("Aucune chaîne à afficher")
        }
    }

    protected enum class Remote(val key: Key) { UP(Key.DirectionUp), DOWN(Key.DirectionDown), LEFT(Key.DirectionLeft), RIGHT(Key.DirectionRight), OK(Key.DirectionCenter) }

    protected fun back() = compose.runOnIdle { activity.get().onBackPressedDispatcher.onBackPressed() }

    /** That of the activity, as the system gives it its keys. */
    protected fun window(): Window = activity.get().window

    /** Where the picture of what plays is drawn. */
    protected fun picture() = Rect().also { activity.get().surfaceView().getGlobalVisibleRect(it) }

    /**
     * Back held on the window of the activity, as the system gives it: down, then its repeats until past the threshold of a long press,
     * then let go unless [release] is false; [release] it later with [letGoOf] and the time it went down.
     */
    protected fun holdBack(release: Boolean = true): Long = compose.runOnIdle {
        val at = SystemClock.uptimeMillis()
        listOf(0L, 400L, 450L, 500L, 550L).forEachIndexed { repeat, after ->
            window().callback.dispatchKeyEvent(KeyEvent(at, at + after, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, repeat))
        }
        at
    }.also { if (release) letGoOf(it) }

    protected fun letGoOf(back: Long) {
        compose.waitForIdle()
        compose.runOnIdle { window().callback.dispatchKeyEvent(KeyEvent(back, back + 700, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0)) }
        compose.waitForIdle()
    }

    /** The activity was asked to end, by the app itself. */
    protected fun isFinishing() = compose.runOnIdle { activity.get().isFinishing }

    protected fun close() {
        activity.pause().stop().destroy()
    }

    /** Home, then the app again. */
    protected fun leaveAndComeBack(meanwhile: () -> Unit = {}) {
        compose.runOnIdle { activity.pause().stop() }
        meanwhile()
        compose.runOnIdle { activity.restart().resume() }
        compose.waitForIdle()
    }

    /**
     * Presses the button that has the app of Android choose a folder. It answers that none was, unless it never does, and this one is in front again, [minutes]
     * later.
     */
    protected fun chooseAFolder(minutes: Long = 1, hasAnswer: Boolean = true) {
        val system = shadowOf(activity.get())
        while (system.nextStartedActivityForResult != null) Unit
        press(Remote.OK)
        compose.waitForIdle()
        val asked = system.nextStartedActivityForResult.intent
        check(asked.action == Intent.ACTION_OPEN_DOCUMENT_TREE)
        compose.runOnIdle { activity.pause().stop() }
        ShadowSystemClock.advanceBy(minutes, TimeUnit.MINUTES)
        compose.runOnIdle {
            activity.restart()
            if (hasAnswer) system.receiveResult(asked, Activity.RESULT_CANCELED, Intent())
            activity.resume()
        }
        compose.waitForIdle()
    }

    /** Has [act] called as the app is left. */
    protected fun onceLeft(act: () -> Unit) = compose.runOnIdle {
        activity.get().lifecycle.addObserver(LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) act() })
    }

    /** Home, then the app again, its first frame a while after: as on a device, where none is drawn behind. */
    protected fun leaveAndComeBackToALateFrame() {
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        activity.pause().stop().restart().resume()
        repeat(10) {
            Thread.sleep(30)
            shadowOf(Looper.getMainLooper()).idle()
            // What the former screens do before that frame, which this does not draw.
            compose.runOnUiThread { compose.mainClock.scheduler.runCurrent() }
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    /** A window of the system over the app, such as the voice assistant: the app is paused, not stopped. */
    protected fun pauseAndResume(meanwhile: () -> Unit = {}) {
        compose.runOnIdle { activity.pause() }
        meanwhile()
        compose.runOnIdle { activity.resume() }
        compose.waitForIdle()
    }

    protected fun press(vararg keys: Remote) = keys.forEach { key ->
        compose.onAllNodes(isFocused() and inFront()).onLast().performKeyInput { pressKey(key.key) }
        compose.waitForIdle()
    }

    /** What is under a dialog keeps its focus for when it closes; of two dialogs, the last one is above. */
    protected fun inFront() = if (compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()) isFocused() else hasAnyAncestor(isDialog())

    protected fun await(text: String) = compose.waitUntilAtLeastOneExists(hasText(text), TIMEOUT_MS)

    protected fun awaitCursor(text: String) = compose.waitUntilExactlyOneExists(hasTestTag(LIST_CURSOR_TAG) and hasText(text), TIMEOUT_MS)

    /** In what is in front: what is under a dialog keeps its focus. */
    protected fun awaitFocus(text: String) = compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isFocused() and inFront() and hasText(text)).fetchSemanticsNodes().size == 1 }

    /** From a channel of the list, to choose one: the rail is under them, and there once they close. */
    protected fun openCards(inUse: String) {
        toTheRail()
        press(Remote.UP)
        compose.waitUntilExactlyOneExists(isFocused() and hasText(inUse) and hasAnyAncestor(hasTestTag(RAIL_TAG)), TIMEOUT_MS)
        press(Remote.OK)
        // Whatever the language of the one in use.
        compose.waitUntilExactlyOneExists(isFocused() and hasAnyAncestor(isDialog()), TIMEOUT_MS)
    }

    /** The same, to change them, on the one [inUse]. */
    protected fun openProfiles(inUse: String) {
        openCards(inUse)
        manage()
        awaitFocus(inUse)
    }

    /** From the cards of the profiles to all that can be done with them. */
    protected fun manage() {
        downTo(MANAGE)
        press(Remote.OK)
        await("Ajouter un profil")
    }

    /** From a channel of the list to the rail, on the TV: by country and theme, Left folds the country of the theme first. */
    protected fun toTheRail() {
        press(Remote.LEFT, Remote.LEFT)
        if (runBlocking { graph.ranking() } == ChannelRanking.COUNTRY_THEME) press(Remote.LEFT)
        compose.waitUntilExactlyOneExists(hasTestTag(RAIL_TAG), TIMEOUT_MS)
    }

    /** From a channel of the list to the entry of the settings in the rail. */
    protected fun toTheSettings() {
        toTheRail()
        press(Remote.UP, Remote.UP)
    }

    /** From any entry of the rail to a channel of the list, by that of the TV. */
    protected fun fromTheRailToTheList() {
        val onTheList = isFocused() and hasText("TV", ignoreCase = true) and hasAnyAncestor(hasTestTag(RAIL_TAG))
        compose.waitUntilExactlyOneExists(hasTestTag(RAIL_TAG), TIMEOUT_MS)
        repeat(5) { if (compose.onAllNodes(onTheList).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        compose.onNode(onTheList).assertExists()
        press(Remote.OK)
        compose.waitUntilExactlyOneExists(hasTestTag(CHANNEL_LIST_TAG), TIMEOUT_MS)
    }

    /** Down until the line [text], a few away at most. */
    protected fun downTo(text: String) {
        repeat(12) { if (compose.onAllNodes(isFocused() and inFront() and hasText(text, substring = true)).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        compose.waitUntilExactlyOneExists(isFocused() and inFront() and hasText(text, substring = true), TIMEOUT_MS)
    }

    /** From a channel of the list; the remote is left on [section]. */
    protected fun openSettings(section: String = "Lecture") {
        toTheSettings()
        awaitFocus("Réglages")
        press(Remote.OK)
        awaitFocus("Lecture")
        toSection(section)
    }

    /** [open] composes some of [lines], functions of [packageName]: their names are those [assertLeftAlone] is to look for. */
    protected fun assertSeen(packageName: String, lines: Set<String>, open: () -> Unit) {
        val composed = composedIn(packageName, open)
        assertTrue("the names of what is composed are seen: $composed", composed.any { it in lines })
    }

    /**
     * From the entry of the settings on the rail, which stays on them: what showed, [lines] of [packageName], is not made again by the panel over it, nor by
     * what is done there, only as the remote comes back to it.
     */
    protected fun assertLeftAlone(packageName: String, lines: Set<String>) {
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        val composed = composedIn(packageName) {
            press(Remote.OK)
            awaitFocus("Lecture")
            press(Remote.DOWN, Remote.DOWN, Remote.RIGHT, Remote.DOWN, Remote.LEFT, Remote.UP)
        }
        assertEquals(emptyList<String>(), composed.filter { it in lines })
    }

    /** From an entry of [section] in the settings, opened from the list: Back goes up to the section, then closes them, and the list is where it was left. */
    protected fun leaveSettings(section: String) {
        back()
        awaitFocus(section)
        back()
        fromTheGroupsToAChannel()
    }

    /** From the list as it was left for the rail, from its groups, to the channel it is on. */
    protected fun fromTheGroupsToAChannel() {
        compose.waitUntilDoesNotExist(hasTestTag(SETTINGS_TAG) or hasTestTag(RAIL_TAG), TIMEOUT_MS)
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(CHANNEL_LIST_TAG), TIMEOUT_MS)
        val inTheGroups = hasTestTag(LIST_CURSOR_TAG) and hasAnyAncestor(hasTestTag(LIST_GROUPS_TAG))
        repeat(3) { if (compose.onAllNodes(inTheGroups).fetchSemanticsNodes().isNotEmpty()) press(Remote.RIGHT) }
        compose.onNode(inTheGroups).assertDoesNotExist()
    }

    /** From a channel of the list and back to it: the list and the guide group the channels as [title] says, chosen in the settings. */
    protected fun rankBy(title: String) {
        openSettings("Liste et guide")
        press(Remote.RIGHT)
        repeat(9) { if (compose.onAllNodes(isFocused() and hasText(RANKING)).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        awaitFocus(RANKING)
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty() }
        downTo(title)
        press(Remote.OK)
        awaitNoDialog()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isFocused() and hasText(RANKING) and hasText(title)).fetchSemanticsNodes().size == 1 }
        leaveSettings("Liste et guide")
    }

    /** Down from any section, as they go round. */
    protected fun toSection(title: String) {
        repeat(9) { if (compose.onAllNodes(isFocused() and hasText(title)).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        awaitFocus(title)
    }

    protected fun type(name: String) {
        // The question may wait for what it is about to be read.
        compose.waitUntilExactlyOneExists(hasSetTextAction(), TIMEOUT_MS)
        compose.onNode(hasSetTextAction()).performTextReplacement(name)
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.waitForIdle()
    }

    protected fun create(name: String) = runBlocking {
        assertTrue(graph.createProfile(name).await().isMade)
        graph.profiles().first { all -> all.any { it.name == name } }.first { it.name == name }.id
    }

    /** From a channel of the first profile, for the one called [name]. */
    protected fun use(name: String) {
        openCards("Profil principal")
        downTo(name)
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.name == name }
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(CHANNEL_LIST_TAG)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }

    /** What another device writes in the record of this one, as the exchanges with the storage of the vault would bring it. Each call is later than the one before. */
    protected fun receive(vararg fields: Pair<String, OverlayValue>) = runBlocking {
        val exchange = graph.deviceSettings.await()
        exchange.settle()
        val record = graph.database.await().overlayFieldQueries.selectMentioning("device/").executeAsList().first().record_id
        // Within what the clocks of two devices may differ by.
        receivedAt = maxOf(receivedAt, app.clock.now().toEpochMilliseconds()) + 1_000
        val merged = graph.overlay.await().merge(fields.map { (field, value) -> OverlayField(record, field, value, Hlc(receivedAt, 0, "another-device")) })
        assertTrue("$merged", merged is HlcResult.Issued)
        exchange.settle()
    }

    /** As the merge of what another device says leaves the database: the profile in use is a child's from then on. */
    protected fun makeItAChildElsewhere() {
        val profile = checkNotNull(graph.profile.value)
        runBlocking { graph.deviceSettings.await() }
        val now = app.clock.now().toEpochMilliseconds()
        runBlocking { graph.database.await() }.profileQueries.receive(profile.name, true, null, null, null, null, null, null, now, now, profile.id)
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.isChild == true }
    }

    protected suspend fun of(profile: String) = graph.overlayEditor.await().profile(profile)

    protected fun inUse() = runBlocking { graph.database.await(); graph.profile.filterNotNull().first().id }

    protected fun pin(digits: String, field: Int = 0) {
        compose.onAllNodes(hasTestTag(PIN_FIELD_TAG))[field].performTextReplacement(digits)
        val told = compose.onAllNodes(hasTestTag(PIN_FIELD_TAG))[field].fetchSemanticsNode().config
        listOf(SemanticsProperties.InputText, SemanticsProperties.EditableText).forEach { assertTrue("$it", told.getOrNull(it)?.text.orEmpty().none(Char::isDigit)) }
        assertTrue("a password", SemanticsProperties.Password in told)
        assertTrue("shown: $digits", digits.isEmpty() || compose.onAllNodes(hasText(digits, substring = true)).fetchSemanticsNodes().isEmpty())
        compose.onAllNodes(hasTestTag(PIN_FIELD_TAG))[field].performImeAction()
        compose.waitForIdle()
    }

    protected fun awaitPin() = compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasTestTag(PIN_FIELD_TAG)).fetchSemanticsNodes().size == 1 }

    protected fun awaitNoDialog() = compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }

    protected fun child(name: String = "Léa"): String = runBlocking {
        assertTrue(graph.createProfile(name, Pin.of(CODE)).await().isMade)
        graph.profiles().first { all -> all.any { it.name == name } }.first { it.name == name }.id
    }

    protected fun holdOk() {
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        compose.waitForIdle()
    }

    /** From the menu of what the cursor is on. */
    protected fun choose(entry: String) {
        holdOk()
        val on = hasTestTag(MENU_CURSOR_TAG) and hasText(entry)
        // What hides a channel, or what holds it, is behind one line.
        val behind = hasTestTag(MENU_CURSOR_TAG) and hasText("Masquer…")
        repeat(15) {
            if (compose.onAllNodes(on).fetchSemanticsNodes().isEmpty()) {
                press(if (entry.startsWith("Masquer ") && compose.onAllNodes(behind).fetchSemanticsNodes().isNotEmpty()) Remote.OK else Remote.DOWN)
            }
        }
        compose.onNode(on).assertExists()
        press(Remote.OK)
    }

    protected companion object {
        const val CODE = "4711"
        const val MANAGE = "Gérer les profils"
        const val RANKING = "Classer les chaînes"
    }
}
