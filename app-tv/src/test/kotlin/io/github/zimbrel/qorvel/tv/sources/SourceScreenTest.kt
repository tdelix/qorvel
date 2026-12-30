package io.github.zimbrel.qorvel.tv.sources

import android.database.sqlite.SQLiteFullException
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.test.pressKey
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.PLAYER_TAG
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.channels.channelRow
import io.github.zimbrel.qorvel.tv.closeKeyboard
import io.github.zimbrel.qorvel.tv.leaveLive
import io.github.zimbrel.qorvel.tv.watchFullScreen
import io.github.zimbrel.qorvel.tv.QorvelApp
import io.github.zimbrel.qorvel.tv.db.damage
import io.github.zimbrel.qorvel.tv.db.damageTable
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.MAC
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.SocketEffect
import okio.BufferedSink
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Adding a source with the arrows and OK alone, texts aside. Fictive values only. */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class SourceScreenTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private enum class Remote(val key: Key) {
        UP(Key.DirectionUp),
        DOWN(Key.DirectionDown),
        LEFT(Key.DirectionLeft),
        RIGHT(Key.DirectionRight),
        OK(Key.DirectionCenter),
        CHANNEL_UP(Key.ChannelUp),
    }

    /** Lets the answers held back go. */
    private val release = CountDownLatch(1)

    @After
    fun tearDown() = release.countDown()

    /** The last text input a field asked the keyboard for. */
    private var input: PlatformTextInputMethodRequest? = null

    private fun show(graph: AppGraph, address: String = ""): ActivityController<ComponentActivity> =
        Robolectric.buildActivity(ComponentActivity::class.java).setup().also { controller ->
            controller.get().setContent {
                InterceptPlatformTextInput({ request, next -> input = request; next.startInputMethod(request) }) {
                    QorvelTheme { QorvelApp(graph, address) }
                }
            }
            // As on a device, and not by Robolectric alone: a field has a cursor, where the focus moves from, and a keyboard.
            controller.windowFocusChanged(true)
        }

    private fun showForm(graph: AppGraph) = show(graph).also { await("Ajouter une source") }

    private fun await(text: String) = compose.waitUntilExactlyOneExists(hasText(text), TIMEOUT_MS)

    private fun awaitChannel(name: String) = compose.waitUntilExactlyOneExists(channelRow(name), TIMEOUT_MS)

    private fun press(vararg keys: Remote) = keys.forEach { key ->
        compose.onNode(isFocused()).performKeyInput { pressKey(key.key) }
        compose.waitForIdle()
    }

    private fun assertFocused(text: String) =
        compose.onNode(isFocused()).assert(hasText(text) or hasAnyDescendant(hasText(text)))

    /** The list keeps the focus of the system: its cursor moves in it. */
    private fun assertCursorOn(text: String) {
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
        compose.onNodeWithTag(LIST_CURSOR_TAG).assert(hasText(text))
    }

    /** Goes down to [field], which must be the next stop, and types [text]. */
    private fun fill(field: SourceField, text: String) {
        press(Remote.DOWN)
        compose.onNodeWithTag(field.tag).assertIsFocused().performTextInput(text)
        compose.waitForIdle()
    }

    /** Down through the name, the last field of every form that adds a source, to Load. */
    private fun load() {
        press(Remote.DOWN)
        if (compose.onAllNodes(hasTestTag(NAME_TAG)).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag(NAME_TAG).assertIsFocused()
            press(Remote.DOWN)
        }
        assertFocused("Charger")
        press(Remote.OK)
    }

    private fun shown(field: SourceField): String =
        compose.onNodeWithTag(field.tag).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun shownName(): String =
        compose.onNodeWithTag(NAME_TAG).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    /** Every text drawn, read aloud or handed to an accessibility service; what a field holds under its dots is in none of them. */
    private fun assertNotOnScreen(vararg values: String) {
        val nodes = compose.onAllNodes(hasText("", substring = true) or hasTestTag("").not(), useUnmergedTree = true).fetchSemanticsNodes()
        val texts = nodes.flatMap { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                listOf(SemanticsProperties.EditableText, SemanticsProperties.InputText).mapNotNull { node.config.getOrNull(it)?.text }
        }
        assertTrue("nothing was read", texts.isNotEmpty())
        values.forEach { value -> assertFalse("on the screen", texts.any { value in it }) }
    }

    private fun AppGraph.allSources() = runBlocking { sources.await().all() }
    private fun AppGraph.secret(field: SecretField) = runBlocking { vault.await().get(field.keyOf(allSources().single().id)) }

    // --- the channels of a source

    private fun showPortal(): ActivityController<ComponentActivity> {
        val graph = app.start()
        add(graph, SourceEntry.Stalker(app.address("/portal.php"), MAC, ""))
        return show(graph).also { awaitChannel("Delta") }
    }

    private fun link(path: String) = """{"js":{"cmd":"ffmpeg ${app.address(path)}"}}"""

    private fun awaitRequest(route: String) {
        val seen = mutableListOf<String>()
        compose.waitUntil(TIMEOUT_MS) { seen += app.routes(); route in seen }
    }

    @Test
    fun zappingDropsTheAddressStillAwaited() {
        app.servePortal()
        showPortal()
        val asked = AtomicInteger()
        app.answer("/portal.php#create_link") {
            val first = asked.incrementAndGet() == 1
            if (first) release.await(30, TimeUnit.SECONDS)
            MockResponse(body = link(if (first) "/play/1" else "/play/2"))
        }

        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { asked.get() == 1 }
        press(Remote.CHANNEL_UP)
        awaitRequest("/play/2")

        release.countDown()
        compose.waitForIdle()
        assertFalse("/play/1" in app.routes())
    }

    @Test
    fun aChannelGetsANewAddressWhenTheAppComesBackToTheFront() {
        app.servePortal()
        val activity = showPortal()
        app.answer("/portal.php#create_link", link("/play/1"))
        press(Remote.OK)
        awaitRequest("/play/1")

        activity.pause().stop()
        compose.waitForIdle()
        app.answer("/portal.php#create_link", link("/play/2"))
        app.routes()
        activity.start().resume()

        val seen = mutableListOf<String>()
        compose.waitUntil(TIMEOUT_MS) { seen += app.routes(); "/play/2" in seen }
        assertFalse("the old address was asked again", "/play/1" in seen)
    }

    // --- one source of each type

    @Test
    fun aChannelThePortalDoesNotGiveSaysWhyAndTheNextIsOneZapAway() {
        app.servePortal()
        app.answer("/portal.php#create_link", """{"js":false}""")
        val activity = showPortal()

        watchFullScreen { press(Remote.OK) }

        await("Le serveur ne répond pas comme prévu. Vérifiez l’adresse et le type de la source.")
        app.answer("/portal.php#create_link", link("/play/2"))
        app.answer("/play/2") { app.heldStream() }
        press(Remote.CHANNEL_UP)
        awaitRequest("/play/2")
        compose.onNodeWithTag(PLAYER_TAG).assertIsDisplayed()
        // The list opens on the group of the channel watched, which is one Right away: the first Back hid the banner.
        leaveLive(compose) { activity.get().onBackPressedDispatcher.onBackPressed() }
        awaitChannel("Delta")
        press(Remote.RIGHT)
        assertCursorOn("Epsilon")
    }

    @Test
    fun anM3uListIsAddedWithTheRemoteAlone() {
        app.serveList()
        val graph = app.start()
        showForm(graph)
        assertFocused("Lien M3U")

        fill(SourceField.LIST_URL, app.address("/list.m3u"))
        load()

        awaitChannel("Beta")
        assertCursorOn("Alpha")
        assertEquals(SourceType.M3U, graph.allSources().single().type)
        assertEquals(app.address("/list.m3u"), graph.secret(SecretField.LIST_URL))
    }

    @Test
    fun anXtreamAccountIsAddedWithTheRemoteAlone() {
        app.serveXtream()
        val graph = app.start()
        showForm(graph)
        press(Remote.RIGHT, Remote.OK)

        fill(SourceField.SERVER, app.address("/panel/"))
        fill(SourceField.USERNAME, USER)
        fill(SourceField.PASSWORD, PASSWORD)
        load()

        awaitChannel("Gamma")
        assertEquals(app.address("/panel"), graph.allSources().single().address()?.url)
        assertEquals(USER, graph.secret(SecretField.USERNAME))
        assertEquals(PASSWORD, graph.secret(SecretField.PASSWORD))
    }

    @Test
    fun aStalkerPortalIsAddedWithTheRemoteAloneWithoutASerialNumber() {
        app.servePortal()
        val graph = app.start()
        showForm(graph)
        press(Remote.RIGHT, Remote.RIGHT, Remote.OK)

        fill(SourceField.PORTAL, app.address("/c/"))
        fill(SourceField.MAC, MAC.lowercase())
        press(Remote.DOWN)
        compose.onNodeWithText("Numéro de série (facultatif)").assertExists()
        load()

        awaitChannel("Delta")
        assertEquals(app.address("/portal.php"), graph.allSources().single().address()?.url)
        assertEquals(MAC, graph.secret(SecretField.MAC))
        assertEquals("", graph.secret(SecretField.SERIAL_NUMBER))
    }

    @Test
    fun aPastedGetPhpLinkBecomesAnXtreamSource() {
        app.serveXtream()
        val graph = app.start()
        showForm(graph)

        fill(SourceField.LIST_URL, app.address("/panel/get.php?username=$USER&password=$PASSWORD&type=m3u_plus"))
        load()

        awaitChannel("Gamma")
        assertEquals(SourceType.XTREAM, graph.allSources().single().type)
        assertEquals(app.address("/panel"), graph.allSources().single().address()?.url)
        assertEquals(PASSWORD, graph.secret(SecretField.PASSWORD))
    }

    // --- what the system may keep of a secret

    /** Goes down through the fields of each type, then back up to the types. */
    private fun openAllFields(check: (SourceField) -> Unit) {
        showForm(app.start())
        SourceType.entries.forEach { type ->
            if (type.ordinal > 0) press(Remote.RIGHT, Remote.OK)
            val fields = SourceField.entries.filter { it.type == type }
            fields.forEach { field ->
                press(Remote.DOWN)
                compose.onNodeWithTag(field.tag).assertIsFocused()
                check(field)
            }
            fields.forEach { _ -> press(Remote.UP) }
        }
    }

    @Test
    fun noEmptyFieldIsSkippedOnTheWayDownNorTheTypeOnTheWayUp() = openAllFields {}

    /** Where Compose would measure past the field: a short button under it, a whole screen of 720 lines, the real widths of the texts. */
    @Test
    @Config(qualifiers = "en-w960dp-h540dp-tvdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun everyFieldIsAStopBetweenTheTypeAndTheShortestButtonBothWays() =
        passEveryField("Add a source", "Load", mapOf(SourceType.XTREAM to "Xtream", SourceType.STALKER to "Stalker portal"))

    /** The longer German labels, on the same screen. */
    @Test
    @Config(qualifiers = "de-w960dp-h540dp-tvdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun everyFieldIsAStopInGermanToo() =
        passEveryField("Quelle hinzufügen", "Laden", mapOf(SourceType.XTREAM to "Xtream", SourceType.STALKER to "Stalker-Portal"))

    /** Down from the type to the first field, from the last field of the type to the name; up from Load to the name, from it to that field. */
    private fun passEveryField(title: String, loadLabel: String, names: Map<SourceType, String>) {
        show(app.start())
        await(title)
        val skipped = mutableListOf<String>()
        fun pass(way: String, expected: SemanticsMatcher, key: Remote) {
            press(key)
            if (!expected.matches(compose.onNode(isFocused()).fetchSemanticsNode())) skipped += way
        }
        fun focus(node: SemanticsMatcher) {
            compose.onNode(node).performSemanticsAction(SemanticsActions.RequestFocus)
            compose.waitForIdle()
        }
        SourceType.entries.forEach { type ->
            if (type.ordinal > 0) {
                compose.onNodeWithText(names.getValue(type)).performSemanticsAction(SemanticsActions.OnClick)
                focus(hasText(names.getValue(type)))
            }
            val fields = SourceField.entries.filter { it.type == type }
            pass("$type, down to ${fields.first()}", hasTestTag(fields.first().tag), Remote.DOWN)
            focus(hasTestTag(fields.last().tag))
            pass("$type, down from ${fields.last()} to the name", hasTestTag(NAME_TAG), Remote.DOWN)
            focus(hasText(loadLabel))
            pass("$type, up from Load to the name", hasTestTag(NAME_TAG), Remote.UP)
            pass("$type, up from the name to ${fields.last()}", hasTestTag(fields.last().tag), Remote.UP)
        }
        assertEquals(emptyList<String>(), skipped)
    }

    // --- the name of the source

    @Test
    fun theNameIsTheLastFieldOfEachTypeAboveLoad() {
        showForm(app.start())
        val labels = mapOf(SourceType.M3U to "Nom de la liste", SourceType.XTREAM to "Nom du compte", SourceType.STALKER to "Nom du compte")
        SourceType.entries.forEach { type ->
            if (type.ordinal > 0) press(Remote.RIGHT, Remote.OK)
            val fields = SourceField.entries.filter { it.type == type }
            fields.forEach { _ -> press(Remote.DOWN) }
            press(Remote.DOWN)
            compose.onNodeWithTag(NAME_TAG).assertIsFocused().assert(hasStateDescription(labels.getValue(type)))
                // It would be read for the name typed there.
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
            press(Remote.DOWN)
            assertFocused("Charger")
            press(Remote.UP)
            repeat(fields.size + 1) { press(Remote.UP) }
        }
    }

    @Test
    fun theNameShowsTheHostOfTheAddressUntilTyped() {
        showForm(app.start())
        press(Remote.RIGHT, Remote.OK)
        fill(SourceField.SERVER, "http://panel.example:8080/live")
        assertEquals("panel.example", shownName())
        compose.onNodeWithTag(SourceField.SERVER.tag).performTextReplacement("http://$USER:$PASSWORD@other.example/x?y=1")
        compose.waitForIdle()
        assertEquals("other.example", shownName())

        compose.onNodeWithTag(NAME_TAG).performTextReplacement("Salon")
        compose.onNodeWithTag(SourceField.SERVER.tag).performTextReplacement("http://third.example")
        compose.waitForIdle()
        assertEquals("Salon", shownName())
        compose.onNodeWithText("Lien M3U").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals("a name typed stays on another type", "Salon", shownName())
    }

    @Test
    fun aProposedNameFollowsTheChosenType() {
        showForm(app.start())
        fill(SourceField.LIST_URL, "http://list.example/a.m3u")
        assertEquals("list.example", shownName())
        press(Remote.UP, Remote.RIGHT, Remote.OK)
        assertEquals("", shownName())
    }

    @Test
    fun theNameTypedIsStoredWithoutTheSpacesAround() {
        app.serveList()
        val graph = app.start()
        showForm(graph)
        fill(SourceField.LIST_URL, app.address("/list.m3u"))
        press(Remote.DOWN)
        compose.onNodeWithTag(NAME_TAG).assertIsFocused().performTextReplacement("  Salon  ")
        press(Remote.DOWN)
        assertFocused("Charger")
        press(Remote.OK)

        awaitChannel("Beta")
        assertEquals("Salon", graph.allSources().single().name)
    }

    /** Untouched, the name is the host of the list. */
    @Test
    fun anUntouchedNameGivesTheHost() = loadList { }

    @Test
    fun anEmptiedNameGivesTheHost() = loadList { compose.onNodeWithTag(NAME_TAG).performTextReplacement("") }

    /** Adds a list, [onName] done on its name, and checks the source took the host of the test server. */
    private fun loadList(onName: () -> Unit) {
        app.serveList()
        val graph = app.start()
        showForm(graph)
        fill(SourceField.LIST_URL, app.address("/list.m3u"))
        press(Remote.DOWN)
        onName()
        press(Remote.DOWN)
        assertFocused("Charger")
        press(Remote.OK)
        awaitChannel("Beta")
        assertEquals(listOf(URI(app.address("/")).host), graph.allSources().map { it.name })
    }

    /** No address: shown once left, unless it holds a secret typed above. */
    @Test
    fun theNameStaysReadableUnlessItHoldsASecret() {
        showForm(app.start())
        press(Remote.RIGHT, Remote.OK)
        fill(SourceField.SERVER, "http://panel.example")
        fill(SourceField.USERNAME, USER)
        fill(SourceField.PASSWORD, PASSWORD)
        press(Remote.DOWN)
        compose.onNodeWithTag(NAME_TAG).performTextReplacement("Salon @ maison ?")
        press(Remote.DOWN)
        assertEquals("Salon @ maison ?", shownName())
        press(Remote.UP)
        compose.onNodeWithTag(NAME_TAG).performTextReplacement("Salon $USER")
        press(Remote.DOWN)
        assertEquals("••••••••", shownName())
    }

    /** Not a credential: in clear, capitalized, with suggestions; the action key loads, the one before goes on. */
    @Test
    fun theNameIsTypedAsASentenceAndItsActionLoads() {
        showForm(app.start())
        press(Remote.RIGHT, Remote.OK)
        fill(SourceField.SERVER, "http://panel.example")
        fill(SourceField.USERNAME, USER)
        fill(SourceField.PASSWORD, PASSWORD)
        fun editor(): EditorInfo {
            press(Remote.OK)
            val editor = EditorInfo()
            compose.runOnIdle { checkNotNull(input) { "no input" }.createInputConnection(editor) }
            input = null
            return editor
        }
        assertEquals(EditorInfo.IME_ACTION_NEXT, editor().imeOptions and EditorInfo.IME_MASK_ACTION)
        press(Remote.DOWN)
        compose.onNodeWithTag(NAME_TAG).assertIsFocused()
        val name = editor()
        assertEquals(EditorInfo.IME_ACTION_GO, name.imeOptions and EditorInfo.IME_MASK_ACTION)
        assertTrue(name.inputType and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES != 0)
        assertTrue(name.inputType and InputType.TYPE_MASK_VARIATION != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        assertTrue(name.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0)
        // The cursor after the proposed name: a letter typed adds to it.
        val selection = compose.onNodeWithTag(NAME_TAG).fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
        assertEquals(TextRange("panel.example".length), selection)
    }

    @Test
    fun noFieldIsGivenToTheAutofillService() = openAllFields { field ->
        val type = compose.onNodeWithTag(field.tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDataType)
        assertEquals(field.name, ContentDataType.None, type)
    }

    /** Some remotes send it for OK. Once the keyboard is open it is its action again; held down, it is one press. */
    @Test
    fun enterOpensTheKeyboardThenIsItsAction() {
        showForm(app.start())
        press(Remote.RIGHT, Remote.OK)
        for ((field, next, enter) in listOf(
            Triple(SourceField.SERVER, SourceField.USERNAME, Key.Enter),
            Triple(SourceField.USERNAME, SourceField.PASSWORD, Key.NumPadEnter),
        )) {
            compose.onNodeWithTag(field.tag).performSemanticsAction(SemanticsActions.RequestFocus)
            compose.waitForIdle()
            input = null
            compose.onNode(isFocused()).performKeyInput {
                keyDown(enter)
                advanceEventTime(1_000)
                keyUp(enter)
            }
            compose.waitForIdle()
            compose.onNodeWithTag(field.tag).assertIsFocused()
            assertTrue("no keyboard on $field", input != null)
            compose.onNode(isFocused()).performKeyInput { pressKey(enter) }
            compose.waitForIdle()
            compose.onNodeWithTag(next.tag).assertIsFocused()
        }
    }

    /** Back closes the keyboard: Enter opens it again, whatever was typed with it, and the empty field can still be left with it open. */
    @Test
    fun enterOpensAgainTheKeyboardThatBackClosed() {
        showForm(app.start())
        press(Remote.RIGHT, Remote.OK)
        compose.onNodeWithTag(SourceField.USERNAME.tag).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        press(Remote.OK)
        compose.onNodeWithTag(SourceField.USERNAME.tag).performTextInput("us")
        for (typed in listOf("us", "")) {
            compose.onNodeWithTag(SourceField.USERNAME.tag).performTextReplacement(typed)
            compose.closeKeyboard()
            input = null
            compose.onNode(isFocused()).performKeyInput { pressKey(Key.Enter) }
            compose.waitForIdle()
            compose.onNodeWithTag(SourceField.USERNAME.tag).assertIsFocused()
            assertTrue("no keyboard on '$typed'", input != null)
        }
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        compose.onNodeWithTag(SourceField.PASSWORD.tag).assertIsFocused()
    }

    /** Once it is closed, what real keys type is sent at once, as without it. */
    @Test
    fun enterAfterRealKeysOnceTheKeyboardIsClosedIsTheAction() {
        showForm(app.start())
        press(Remote.RIGHT, Remote.OK)
        fill(SourceField.SERVER, "http://panel")
        press(Remote.OK)
        compose.closeKeyboard()
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.One) }
        compose.waitForIdle()
        assertEquals("http://panel1", shown(SourceField.SERVER))
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        compose.onNodeWithTag(SourceField.USERNAME.tag).assertIsFocused()
    }

    /** Digits of the remote, or a keyboard of its own: what they typed is sent as before. */
    @Test
    fun enterAfterTypingWithRealKeysIsTheActionAtOnce() {
        showForm(app.start())
        press(Remote.RIGHT, Remote.OK)
        fill(SourceField.SERVER, "http://panel.example")
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        compose.onNodeWithTag(SourceField.USERNAME.tag).assertIsFocused()
    }

    @Test
    fun theKeyboardIsToldNotToLearnTheCredentials() {
        val credentials = mutableSetOf<SourceField>()
        openAllFields { field ->
            press(Remote.OK)
            val editor = EditorInfo()
            compose.runOnIdle { checkNotNull(input) { "no input on $field" }.createInputConnection(editor) }
            input = null
            if (editor.inputType and InputType.TYPE_MASK_VARIATION == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) credentials += field
        }
        assertEquals(setOf(SourceField.USERNAME, SourceField.PASSWORD, SourceField.MAC, SourceField.SERIAL_NUMBER), credentials)
    }

    // --- nothing in clear, failures

    @Test
    fun aSecretTurnsIntoDotsOnceLeftAndAFailureShowsNone() {
        app.answer("/panel/player_api.php") { MockResponse(code = 403) }
        val graph = app.start()
        showForm(graph)
        press(Remote.RIGHT, Remote.OK)
        fill(SourceField.SERVER, app.address("/panel"))
        fill(SourceField.USERNAME, USER)
        assertEquals("readable while typed", USER, shown(SourceField.USERNAME))
        fill(SourceField.PASSWORD, PASSWORD)
        assertEquals("••••••••", shown(SourceField.USERNAME))
        assertEquals(app.address("/panel"), shown(SourceField.SERVER))
        load()

        await("Le fournisseur refuse ce nom d’utilisateur ou ce mot de passe.")
        assertNotOnScreen(USER, PASSWORD)
        assertEquals(emptyList<Any>(), graph.allSources())

        // The form is kept: the same key tries it again.
        app.serveXtream()
        press(Remote.OK)
        awaitChannel("Gamma")
    }

    @Test
    fun anAddressThatHoldsACredentialIsHiddenToo() {
        showForm(app.start())
        press(Remote.RIGHT, Remote.OK)
        fill(SourceField.SERVER, "http://panel.invalid/live/$USER/$PASSWORD")
        fill(SourceField.USERNAME, USER)
        fill(SourceField.PASSWORD, PASSWORD)
        load()
        compose.waitForIdle()
        assertNotOnScreen(USER, PASSWORD)
    }

    @Test
    fun theMacAndALinkPastedAsAServerAreHiddenToo() {
        showForm(app.start())
        press(Remote.RIGHT, Remote.OK)
        fill(SourceField.SERVER, "http://panel.invalid/get.php?username=$USER&password=$PASSWORD")
        press(Remote.UP, Remote.RIGHT, Remote.OK)
        press(Remote.DOWN)
        fill(SourceField.MAC, MAC)
        fill(SourceField.SERIAL_NUMBER, "FICTIVESERIAL")
        press(Remote.DOWN)
        assertNotOnScreen(MAC, "FICTIVESERIAL")
        press(Remote.UP, Remote.UP, Remote.UP, Remote.UP)
        press(Remote.LEFT, Remote.OK)
        assertNotOnScreen(USER, PASSWORD)
    }

    @Test
    fun aListThatFailsToImportLeavesNoSource() {
        app.answer("/list.m3u") { MockResponse(code = 503) }
        val graph = app.start()
        showForm(graph)
        fill(SourceField.LIST_URL, app.address("/list.m3u"))
        load()

        await("Chargement impossible : le serveur a répondu 503.")
        assertEquals(emptyList<Any>(), graph.allSources())
        compose.onNodeWithText("Sources enregistrées").assertDoesNotExist()
    }

    @Test
    fun anEmptyListSaysSoAndLeavesNoSource() {
        app.answer("/list.m3u", "#EXTM3U\n")
        val graph = app.start()
        showForm(graph)
        fill(SourceField.LIST_URL, app.address("/list.m3u"))
        load()
        await("Aucune chaîne dans cette liste.")
        assertEquals(emptyList<Any>(), graph.allSources())
        compose.onNodeWithText("Sources enregistrées").assertDoesNotExist()
    }

    @Test
    fun channelsLeftOutAreSaid() {
        app.answer("/list.m3u", "#EXTM3U\n#EXTINF:-1,Alpha\nhttp://stream.invalid/1\n#EXTINF:-1,Long\nhttp://stream.invalid/${"x".repeat(9_000)}\n")
        showForm(app.start())
        fill(SourceField.LIST_URL, app.address("/list.m3u"))
        load()
        await("1 chaîne ignorée, car ses données sont trop longues")
        compose.onNode(channelRow("Alpha")).assertIsDisplayed()
    }

    // --- progress

    /** More than a batch of channels, the end of the answer held back until [release]. */
    private fun serveHeldXtream() {
        app.serveXtream()
        // Names the channel database does not know: it would put many of them under the country of a real channel.
        val streams = (1..600).map { """{"stream_id":$it,"name":"Fictive $it","category_id":"1"}""" }
        app.answer("/panel/player_api.php#get_live_streams") {
            MockResponse.Builder().body(object : MockResponseBody {
                override val contentLength = -1L
                override fun writeTo(sink: BufferedSink) {
                    sink.writeUtf8("[" + streams.take(550).joinToString(",")).flush()
                    release.await(30, TimeUnit.SECONDS)
                    sink.writeUtf8("," + streams.drop(550).joinToString(",") + "]")
                }
            }).onResponseEnd(SocketEffect.CloseSocket()).build()
        }
    }

    private fun addHeldXtream() {
        serveHeldXtream()
        press(Remote.RIGHT, Remote.OK)
        fill(SourceField.SERVER, app.address("/panel"))
        fill(SourceField.USERNAME, USER)
        fill(SourceField.PASSWORD, PASSWORD)
        load()
        await("500 chaînes reçues…")
    }

    @Test
    fun theImportShowsItsProgressAndCancellingLeavesNoSource() {
        val graph = app.start()
        showForm(graph)
        addHeldXtream()
        assertFocused("Chargement…")

        press(Remote.RIGHT)
        assertFocused("Annuler")
        press(Remote.OK)

        compose.waitUntilDoesNotExist(hasText("Annuler"), TIMEOUT_MS)
        assertFocused("Charger")
        assertEquals(emptyList<Any>(), graph.allSources())
        assertEquals("••••••••", shown(SourceField.PASSWORD))
        assertNotOnScreen(USER, PASSWORD)
    }

    /** Cancel goes with the import, whatever ends it: the remote is on the button beside it. */
    @Test
    fun anImportThatFailsUnderCancelLeavesTheRemoteOnLoad() {
        app.answer("/list.m3u") {
            release.await(30, TimeUnit.SECONDS)
            MockResponse(code = 503)
        }
        showForm(app.start())
        fill(SourceField.LIST_URL, app.address("/list.m3u"))
        load()
        await("Annuler")
        press(Remote.RIGHT)
        assertFocused("Annuler")
        release.countDown()
        await("Chargement impossible : le serveur a répondu 503.")
        compose.waitForIdle()
        assertFocused("Charger")
    }

    /** Back during the import is Cancel: it neither leaves the app nor asks to; the next one does. */
    @Test
    fun backDuringTheImportCancelsIt() {
        val graph = app.start()
        val activity = showForm(graph)
        addHeldXtream()
        activity.get().onBackPressedDispatcher.onBackPressed()

        compose.waitUntilDoesNotExist(hasText("Annuler"), TIMEOUT_MS)
        assertFalse(activity.get().isFinishing)
        assertFocused("Charger")
        assertEquals(emptyList<Any>(), graph.allSources())
        assertEquals("••••••••", shown(SourceField.PASSWORD))
        activity.get().onBackPressedDispatcher.onBackPressed()
        await("Quitter QorveL ?")
    }

    /** A long Back does nothing then, its release included. */
    @Test
    fun aLongBackDuringTheImportLeavesItGoOn() {
        val activity = showForm(app.start())
        addHeldXtream()
        val at = SystemClock.uptimeMillis()
        compose.runOnIdle {
            listOf(0L, 400L, 450L, 500L, 550L).forEachIndexed { repeat, after ->
                activity.get().window.callback.dispatchKeyEvent(KeyEvent(at, at + after, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, repeat))
            }
        }
        compose.runOnIdle { activity.get().window.callback.dispatchKeyEvent(KeyEvent(at, at + 700, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0)) }
        compose.waitForIdle()
        assertFalse(activity.get().isFinishing)
        compose.onNodeWithText("Quitter QorveL ?").assertDoesNotExist()
        assertFocused("Chargement…")
        release.countDown()
        awaitChannel("Fictive 1")
    }

    /** Cancel stands beside Load during the import: up from it is the name too. */
    @Test
    fun upFromCancelIsTheName() {
        showForm(app.start())
        addHeldXtream()
        press(Remote.RIGHT)
        assertFocused("Annuler")
        press(Remote.UP)
        compose.onNodeWithTag(NAME_TAG).assertIsFocused()
    }

    @Test
    fun theImportEndsWithoutItsScreen() {
        val graph = app.start()
        val activity = showForm(graph)
        addHeldXtream()

        activity.pause().stop().destroy()
        release.countDown()
        compose.waitUntil(TIMEOUT_MS) { graph.sourceFlow.state.value is SourceState.Watching }

        show(graph)
        awaitChannel("Fictive 1")
        assertEquals(600, runBlocking { graph.channels.await().names(graph.allSources().single().id) }.size)
    }

    // --- the vault

    @Test
    fun aDeviceThatCannotKeepSecretsIsAnnouncedBeforeTheEntry() {
        showForm(app.start(key = null))
        compose.onNodeWithText(MEMORY_ONLY).assertIsDisplayed()
    }

    @Test
    fun aDeviceThatKeepsThemSaysNothing() {
        showForm(app.start())
        compose.onNodeWithText(MEMORY_ONLY).assertDoesNotExist()
    }

    @Test
    fun aSourceWithoutItsSecretsAsksThemAloneThenIsImported() {
        app.serveXtream()
        add(app.start(), SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        val key = AesGcmCipher.sessionKey()
        val graph = app.start(key)

        show(graph)
        await("Identifiants à ressaisir")
        compose.onNodeWithTag(SourceField.USERNAME.tag).assertIsFocused().performTextInput(USER)
        compose.onNodeWithTag(SourceField.SERVER.tag).assertDoesNotExist()
        compose.onNodeWithText("Lien M3U").assertDoesNotExist()
        compose.onNodeWithTag(NAME_TAG).assertDoesNotExist()
        fill(SourceField.PASSWORD, "other-pass")
        load()

        awaitChannel("Gamma")
        assertEquals("other-pass", graph.secret(SecretField.PASSWORD))
        assertTrue("/panel/player_api.php#get_live_streams" in app.routes())
    }

    @Test
    fun backFromTheSecretsShowsTheFormAndTheSavedSources() {
        add(app.start(), SourceEntry.Stalker("http://portal.invalid/c/", MAC, ""))
        val activity = show(app.start())
        await("Identifiants à ressaisir")
        compose.onNodeWithTag(SourceField.MAC.tag).assertIsFocused()

        activity.get().onBackPressedDispatcher.onBackPressed()

        await("Ajouter une source")
        compose.onNodeWithText("portal.invalid").assertIsDisplayed()
        press(Remote.RIGHT, Remote.RIGHT, Remote.RIGHT)
        assertFocused("portal.invalid")
        press(Remote.OK)
        await("Identifiants à ressaisir")
    }

    /** The saved sources are on the right, a little higher: Up from the first secret is not the way to them. */
    @Test
    @Config(qualifiers = "en-w960dp-h540dp-tvdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun upFromTheFirstSecretStaysInTheForm() {
        add(app.start(), SourceEntry.Stalker("http://portal.invalid/c/", MAC, ""))
        show(app.start())
        await("Sign-in details needed again")
        compose.onNodeWithTag(SourceField.MAC.tag).assertIsFocused()

        press(Remote.UP)
        compose.onNodeWithTag(SourceField.MAC.tag).assertIsFocused()
    }

    /** Stores [entry] without its channels, as an app killed during its first import leaves it. */
    private fun add(graph: AppGraph, entry: SourceEntry) = runBlocking {
        val resolved = entry.resolve()
        val address = resolved.addresses.single()
        graph.sources.await().add(address.host.substringBefore(':'), address, resolved.secrets)
    }

    // --- the data that does not open

    private val fullMessage = "Il n’y a plus assez de place libre sur cet appareil pour ouvrir les données de QorveL. Libérez-en, puis réessayez."
    private val closedMessage = "Les données de QorveL ne s’ouvrent pas sur cet appareil. Réessayez. Si cela continue, redémarrez l’appareil."

    @Test
    fun aFullStorageIsSaidAndTriedAgainWithTheRemote() {
        var full = true
        val opening = Semaphore(0)
        show(app.start { if (full) throw SQLiteFullException() else opening.acquire() })
        await(fullMessage)
        assertFocused("Réessayer")

        press(Remote.OK)
        await("Réessayer")
        assertFocused("Réessayer")
        compose.onNodeWithText(fullMessage).assertIsDisplayed()

        full = false
        press(Remote.OK)
        // Still there, with the focus, while the data opens.
        assertFocused("Ouverture…")
        opening.release()
        await("Ajouter une source")
        compose.onNodeWithText(fullMessage).assertDoesNotExist()
    }

    @Test
    fun dataThatDoesNotOpenIsSaidWithoutItsReason() {
        show(app.start { error("secret detail") })

        await(closedMessage)
        assertFocused("Réessayer")
    }

    @Test
    @Config(qualifiers = "de-w960dp-h540dp")
    fun dataThatDoesNotOpenIsSaidInTheLanguageOfTheSystem() {
        show(app.start { throw SQLiteFullException() })

        await("Erneut versuchen")
        compose.onNodeWithText("Daten nicht verfügbar").assertIsDisplayed()
    }

    private val damagedMessage = "Les données de QorveL sur cet appareil sont abîmées et illisibles. Rien n’a été effacé. Réessayez, ou repartez de zéro avec des données vides."
    private val inUseMessage = "Une partie des données de QorveL sur cet appareil est abîmée. Rien n’a été effacé. Redémarrez l’appareil : QorveL vérifiera alors ses données et vous dira quoi faire."
    private val notSetAsideMessage = "Les données abîmées n’ont pas pu être mises de côté. Rien n’est perdu. Réessayez, ou redémarrez l’appareil."

    @Test
    fun damagedDataIsSetAsideOnlyOnceConfirmedWithTheRemote() {
        app.database.damage()
        val damaged = app.database.readBytes()
        val activity = show(app.start())
        await(damagedMessage)
        compose.onNodeWithText(fullMessage).assertDoesNotExist()
        assertFocused("Réessayer")
        press(Remote.OK)
        await("Réessayer")

        // Asked, then given up: by the button that has the focus, and by Back.
        press(Remote.DOWN)
        assertFocused("Repartir de zéro")
        press(Remote.OK)
        await("Repartir de zéro ?")
        assertFocused("Annuler")
        press(Remote.OK)
        await(damagedMessage)
        assertFocused("Réessayer")
        press(Remote.DOWN, Remote.OK)
        await("Repartir de zéro ?")
        activity.get().onBackPressedDispatcher.onBackPressed()
        await(damagedMessage)
        assertArrayEquals(damaged, app.database.readBytes())

        press(Remote.DOWN, Remote.OK)
        await("Repartir de zéro ?")
        press(Remote.DOWN)
        assertFocused("Repartir de zéro")
        press(Remote.OK)

        await("Ajouter une source")
        assertArrayEquals(damaged, File(app.database.path + ".aside", app.database.name).readBytes())
    }

    @Test
    fun damagedDataThatCannotBeSetAsideIsSaidAndKept() {
        app.database.damage()
        val damaged = app.database.readBytes()
        // Nothing can be moved to the folder of the copy.
        val folder = File(app.database.path + ".aside.part").apply { mkdirs(); resolve("x").writeText("x"); setWritable(false) }
        show(app.start())
        await(damagedMessage)

        press(Remote.DOWN, Remote.OK, Remote.DOWN, Remote.OK)
        await(notSetAsideMessage)
        assertFocused("Réessayer")
        assertArrayEquals(damaged, app.database.readBytes())

        folder.setWritable(true)
        press(Remote.DOWN, Remote.OK, Remote.DOWN, Remote.OK)
        await("Ajouter une source")
    }

    @Test
    fun onlyDamagedDataOffersToStartOver() {
        show(app.start { throw SQLiteFullException() })
        await(fullMessage)

        compose.onNodeWithText("Repartir de zéro").assertDoesNotExist()
    }

    @Test
    fun aSourceThatReadsADamagedTableSaysWhatToDo() {
        runBlocking { app.start().importer.await() }
        app.stop()
        app.database.damageTable("source")

        show(app.start())

        await(inUseMessage)
    }

    // --- the next launches

    @Test
    fun theNextLaunchOpensTheFirstSource() {
        app.serveList("/a.m3u", "Alpha")
        app.serveList("/b.m3u", "Beta")
        val key = AesGcmCipher.sessionKey()
        val first = app.start(key)
        add(first, SourceEntry.M3u(app.address("/a.m3u")))
        add(first, SourceEntry.M3u(app.address("/b.m3u")))

        // Neither has its channels: the first one, and it alone, is imported.
        val activity = show(app.start(key))
        awaitChannel("Alpha")
        assertEquals(listOf("/a.m3u"), app.routes())
        activity.pause().stop().destroy()

        show(app.start(key))
        awaitChannel("Alpha")
        assertEquals("the list was already there", emptyList<String>(), app.routes())
    }

    @Test
    fun aSourceWithoutItsSecretsComesBeforeTheFirstOne() {
        app.serveList()
        val graph = app.start()
        add(graph, SourceEntry.M3u(app.address("/list.m3u")))
        add(graph, SourceEntry.Stalker("http://portal.invalid/c/", MAC, ""))
        runBlocking {
            val last = graph.sources.await().all().single { it.type == SourceType.STALKER }
            graph.vault.await().remove(SecretField.MAC.keyOf(last.id))
        }

        show(graph)

        await("Identifiants à ressaisir")
        compose.onNodeWithTag(SourceField.MAC.tag).assertIsFocused()
        assertEquals(emptyList<String>(), app.routes())
    }

    @Test
    fun theFormOverAListShowsTheSavedSourcesOpen() {
        app.serveList()
        val graph = app.start()
        add(graph, SourceEntry.M3u(app.address("/list.m3u")))
        show(graph)
        awaitChannel("Alpha")

        compose.runOnIdle { graph.sourceFlow.edit() }

        await("Ajouter une source")
        compose.onNodeWithText("Sources enregistrées").assertIsDisplayed()
        press(Remote.RIGHT, Remote.RIGHT, Remote.RIGHT, Remote.OK)
        awaitChannel("Alpha")
    }

    @Test
    fun aFirstImportCutShortIsTriedOnceThenLeavesTheFormAndTheSource() {
        app.answer("/list.m3u") { MockResponse(code = 503) }
        val graph = app.start()
        add(graph, SourceEntry.M3u(app.address("/list.m3u")))

        show(graph)

        await("Chargement impossible : le serveur a répondu 503.")
        compose.onNodeWithText("Ajouter une source").assertIsDisplayed()
        compose.waitForIdle()
        assertEquals(listOf("/list.m3u"), app.routes())
        assertEquals(1, graph.allSources().size)
        assertEquals(1, compose.onAllNodesWithText(graph.allSources().single().name).fetchSemanticsNodes().size)
    }

    @Test
    fun anAccountSlowToAnswerAtOpeningIsSaidAndCanBeCancelled() {
        app.serveXtream()
        app.answer("/panel/player_api.php") {
            release.await(30, TimeUnit.SECONDS)
            MockResponse(code = 403)
        }
        val graph = app.start()
        add(graph, SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))

        show(graph)

        await("Annuler")
        compose.onNodeWithText("Annuler").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntilDoesNotExist(hasText("Annuler"), TIMEOUT_MS)
        assertEquals("the source stays", 1, graph.allSources().size)
    }

    @Test
    fun anAccountExpiredSinceIsSaidWhenItsSourceIsImportedAgain() {
        app.answer("/panel/player_api.php", """{"user_info":{"auth":1,"status":"Expired"}}""")
        val graph = app.start()
        add(graph, SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))
        show(graph)
        await("Ce compte a expiré.")
        assertEquals(1, graph.allSources().size)
    }

    @Test
    fun theSameSourceAddedTwiceIsSavedTwice() {
        app.serveList()
        val graph = app.start()
        add(graph, SourceEntry.M3u(app.address("/list.m3u")))
        show(graph)
        awaitChannel("Alpha")
        compose.runOnIdle { graph.sourceFlow.edit() }
        await("Ajouter une source")
        fill(SourceField.LIST_URL, app.address("/list.m3u"))
        load()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(channelRow("Alpha")).fetchSemanticsNodes().size == 2 }
        assertEquals(2, graph.allSources().size)
    }

    @Test
    fun theLaunchExtraOfADebugBuildImportsTheSameSourceAgain() {
        app.serveList()
        val key = AesGcmCipher.sessionKey()
        val graph = app.start(key)
        val first = show(graph, app.address("/list.m3u"))
        awaitChannel("Alpha")
        first.pause().stop().destroy()

        app.serveList(names = arrayOf("Omega"))
        val restarted = app.start(key)
        show(restarted, app.address("/list.m3u"))
        awaitChannel("Omega")
        assertEquals(1, restarted.allSources().size)
    }

    private companion object {
        /** The name of the source, under the fields of every type when one is added. */
        const val NAME_TAG = "source-field-NAME"
        const val MEMORY_ONLY = "Cet appareil ne peut pas garder les identifiants : ils seront redemandés au prochain démarrage de QorveL."
    }
}
