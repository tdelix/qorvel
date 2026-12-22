package io.github.zimbrel.qorvel.tv

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_PLACEHOLDER_TAG
import io.github.zimbrel.qorvel.tv.live.INSET_TAG
import io.github.zimbrel.qorvel.tv.organize.MENU_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.organize.PANEL_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.search.SEARCH_TAG
import io.github.zimbrel.qorvel.tv.remote.GestureTiming
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.MAC
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** From the list to the live and back, over the whole app. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class WatchScreensTest {

    @get:Rule(order = 0)
    val app = SourceTestApp()

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val release = CountDownLatch(1)
    private lateinit var activity: ActivityController<ComponentActivity>
    private lateinit var graph: AppGraph

    @After
    fun tearDown() = release.countDown()

    private fun show(graph: AppGraph) {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent { QorvelTheme { QorvelApp(graph, "") } }
    }

    private suspend fun add(graph: AppGraph, entry: SourceEntry): String {
        val resolved = entry.resolve()
        return graph.sources.await().add(resolved.addresses.single().host.substringBefore(':'), resolved.addresses.single(), resolved.secrets)
    }

    /** A portal of two channels, Delta and Epsilon, its list in place, then shown. */
    private fun showPortal(graph: AppGraph = app.start()): String {
        app.servePortal()
        app.answer("/portal.php#create_link", """{"js":{"cmd":"ffmpeg ${app.address("/play")}"}}""")
        val id = runBlocking { add(graph, SourceEntry.Stalker(app.address("/portal.php"), MAC, "")).also { graph.importer.await().import(it) } }
        show(graph)
        awaitCursor("Delta")
        app.routes()
        return id
    }

    private fun await(text: String) = compose.waitUntilExactlyOneExists(hasText(text), TIMEOUT_MS)

    private fun awaitCursor(text: String) = compose.waitUntilExactlyOneExists(hasTestTag(LIST_CURSOR_TAG) and hasText(text), TIMEOUT_MS)

    private fun isListShown() = compose.onAllNodes(hasTestTag(CHANNEL_LIST_TAG)).fetchSemanticsNodes().isNotEmpty()

    private enum class Remote(val key: Key) {
        UP(Key.DirectionUp),
        DOWN(Key.DirectionDown),
        LEFT(Key.DirectionLeft),
        RIGHT(Key.DirectionRight),
        OK(Key.DirectionCenter),
        CHANNEL_UP(Key.ChannelUp),
        CHANNEL_DOWN(Key.ChannelDown),
        GUIDE(Key.Guide),
    }

    private fun press(vararg keys: Remote) = keys.forEach { key ->
        compose.onNode(isFocused()).performKeyInput { pressKey(key.key) }
        compose.waitForIdle()
    }

    private fun back() = activity.get().onBackPressedDispatcher.onBackPressed()

    /** The channel under the remote on the whole screen: in the window first, then out of it. */
    private fun watch() = watchFullScreen { press(Remote.OK) }

    private fun isPlayerFocused() = compose.onAllNodes(hasTestTag(PLAYER_TAG) and isFocused()).fetchSemanticsNodes().isNotEmpty()

    private fun doubleBack() {
        back()
        back()
        compose.waitForIdle()
    }

    private fun quit() = compose.onNode(hasText("Quitter") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)

    private val seen = mutableListOf<String>()

    private fun links() = run { seen += app.routes(); seen.count { it == "/portal.php#create_link" } }

    private fun awaitLinks(count: Int) = compose.waitUntil(TIMEOUT_MS) { links() == count }

    /** One Back, not taken for the first of two. */
    private fun singleBack() {
        back()
        compose.mainClock.advanceTimeBy(GestureTiming.DEFAULT_DOUBLE_TAP_MILLIS + 100)
        compose.waitForIdle()
    }

    /**
     * From the whole screen, its banner hidden, Back opens the list on the column of the groups, on the group of the channel: the settings
     * are one Left, one Up and OK from there. Left opens it on the channel, as before.
     */
    @Test
    fun backFromTheWholeScreenOpensTheListOnTheGroupOfTheChannel() {
        showPortal()
        press(Remote.DOWN)
        awaitCursor("Epsilon")
        watch()
        awaitLinks(1)
        // The banner first.
        singleBack()
        assertTrue(!isListShown())
        singleBack()
        assertTrue(isListShown())
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
        assertTrue("on the column, not on the channel", compose.onAllNodes(hasTestTag(LIST_CURSOR_TAG) and hasText("Epsilon")).fetchSemanticsNodes().isEmpty())
        press(Remote.RIGHT)
        awaitCursor("Epsilon")
        press(Remote.LEFT, Remote.LEFT, Remote.UP)
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Réglages"), TIMEOUT_MS)
        compose.onNode(hasText("OK : ouvrir · Gauche : quitter · Droite : revenir à l’écran")).assertExists()
        press(Remote.OK)
        compose.waitUntilAtLeastOneExists(hasText("Lecture"), TIMEOUT_MS)
        assertEquals("the channel played on", 1, links())
    }

    @Test
    fun leftFromTheWholeScreenStillOpensTheListOnTheChannel() {
        showPortal()
        press(Remote.DOWN)
        awaitCursor("Epsilon")
        watch()
        awaitLinks(1)
        press(Remote.LEFT)
        awaitCursor("Epsilon")
    }

    @Test
    fun theListOpensOverTheChannelWhichPlaysOn() {
        showPortal()
        watch()
        awaitLinks(1)
        assertTrue(!isListShown())
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()

        leaveLive(compose, ::back)
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
        // On the column of the groups: the channel is one Right away.
        press(Remote.RIGHT)
        awaitCursor("Delta")
        press(Remote.DOWN)
        awaitCursor("Epsilon")

        // Back goes to its group, then to the rail, whose first entry gives it back as it was; OK on what plays gives the live as it was.
        back()
        assertTrue(isListShown())
        back()
        press(Remote.OK, Remote.RIGHT)
        awaitCursor("Epsilon")
        press(Remote.UP)
        awaitCursor("Delta")
        press(Remote.OK)
        assertTrue(!isListShown())
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        press(Remote.LEFT)
        awaitCursor("Delta")
        press(Remote.LEFT)
        assertTrue("to its group", isListShown())
        press(Remote.LEFT, Remote.OK, Remote.RIGHT, Remote.OK)
        assertTrue(!isListShown())

        // From the channel, Back goes to its group first, the window playing on.
        press(Remote.LEFT)
        awaitCursor("Delta")
        back()
        compose.waitUntilDoesNotExist(hasTestTag(LIST_CURSOR_TAG) and hasText("Delta"), TIMEOUT_MS)
        assertTrue(isListShown())
        compose.onNodeWithTag(INSET_TAG).assertExists()
        press(Remote.RIGHT)
        awaitCursor("Delta")
        // Two Backs lead to the rail, which gives the list back; OK on its channel is the way to the live.
        doubleBack()
        press(Remote.OK, Remote.RIGHT, Remote.OK)
        assertTrue(!isListShown())
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        assertEquals("the channel was asked again", 1, links())
    }

    private fun programmesTop() = compose.onAllNodesWithText("1 · Delta").fetchSemanticsNodes().maxOf { it.boundsInRoot.top }

    private fun windowSays(text: String) = compose.onAllNodes(hasAnyAncestor(hasTestTag(INSET_PLACEHOLDER_TAG)) and hasText(text)).fetchSemanticsNodes().isNotEmpty()

    /**
     * The window is above the programmes whether something plays or not. Empty, it shows the channel under the remote and asks nothing of
     * the provider; OK puts that channel in it, the list staying; OK again gives it the whole screen, the same stream going on.
     */
    /** The channels watched last do not move under the remote: they are read again as the list opens over the whole screen. */
    @Test
    fun theChannelsWatchedLastAreReadAgainAsTheListOpens() {
        val graph = app.start()
        showPortal(graph)
        runBlocking {
            val delta = graph.channelLists().filterNotNull().first().channels.entries.single { it.value.name == "Delta" }.key
            graph.watched(graph.profile.filterNotNull().first().id, delta, 10.seconds).join()
        }
        compose.waitForIdle()
        compose.onAllNodes(hasText(RECENT)).assertCountEquals(0)

        watch()
        awaitLinks(1)
        leaveLive(compose, ::back)
        // On the column of the groups: the channel is one Right away.
        press(Remote.RIGHT)
        awaitCursor("Delta")
        compose.waitUntilExactlyOneExists(hasText(RECENT), TIMEOUT_MS)
    }

    @Test
    fun theWindowIsAlwaysThereAndTheFirstOkPlaysInItTheSecondOnTheWholeScreen() {
        val graph = app.start()
        showPortal(graph)
        compose.waitUntil(TIMEOUT_MS) { windowSays("OK : regarder ici") && windowSays("1 · Delta") }
        val corner = compose.onNodeWithTag(INSET_TAG).fetchSemanticsNode().boundsInRoot
        val top = programmesTop()
        assertTrue("the programmes are under $corner", top >= corner.bottom)
        press(Remote.DOWN)
        awaitCursor("Epsilon")
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitUntil(TIMEOUT_MS) { windowSays("2 · Epsilon") }
        press(Remote.UP)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitUntil(TIMEOUT_MS) { windowSays("1 · Delta") }
        assertEquals("nothing asked of the provider", 0, links())
        assertFalse(graph.priority.isPlaying)

        press(Remote.OK)
        awaitLinks(1)
        assertTrue("the list stays", isListShown())
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
        awaitCursor("Delta")
        compose.onNodeWithTag(INSET_PLACEHOLDER_TAG).assertDoesNotExist()
        assertEquals("the programmes do not move", top, programmesTop())
        assertTrue("the refreshes are held back", graph.priority.isPlaying)
        val surface = activity.get().surfaceView()

        press(Remote.OK)
        assertTrue(!isListShown())
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        assertSame(surface, activity.get().surfaceView())

        // Back gives the list again, the channel playing on in its window.
        leaveLive(compose, ::back)
        // On the column of the groups: the channel is one Right away.
        press(Remote.RIGHT)
        awaitCursor("Delta")
        compose.onNodeWithTag(INSET_TAG).assertExists()
        compose.onNodeWithTag(INSET_PLACEHOLDER_TAG).assertDoesNotExist()
        assertSame(surface, activity.get().surfaceView())
        assertEquals("asked again", 1, links())

        // A double Back on the whole screen stops it: the window is empty again.
        press(Remote.OK)
        assertTrue(!isListShown())
        doubleBack()
        awaitCursor("Delta")
        compose.waitUntil(TIMEOUT_MS) { windowSays("OK : regarder ici") }
        assertEquals(top, programmesTop())
        assertFalse(graph.priority.isPlaying)
        assertEquals(1, links())
    }

    /** One channel in the window at a time: the other one is stopped before it is asked for, and OK on it once more is the whole screen. */
    @Test
    fun okPutsAnotherChannelInTheWindowAndTheSameOneOnTheWholeScreen() {
        val graph = app.start()
        showPortal(graph)
        press(Remote.OK)
        awaitLinks(1)

        press(Remote.DOWN, Remote.OK)
        assertTrue(isListShown())
        awaitCursor("Epsilon")
        awaitLinks(2)
        graph.streamGate.awaitClosed()
        press(Remote.UP, Remote.OK)
        awaitLinks(3)
        assertTrue(isListShown())

        press(Remote.DOWN, Remote.OK, Remote.OK)
        awaitLinks(4)
        assertTrue(!isListShown())
        await("Epsilon")
        press(Remote.CHANNEL_UP)
        await("Delta")
        awaitLinks(5)

        leaveLive(compose, ::back)
        // On the column of the groups: the channel is one Right away.
        press(Remote.RIGHT)
        awaitCursor("Delta")
        press(Remote.OK)
        assertTrue(!isListShown())
        assertTrue(isPlayerFocused())
        assertEquals(5, links())
    }

    /** Both channels are in the favourites, the other way round, and in the group below: the zap goes round the favourites. */
    @Test
    fun aChannelWatchedFromTheFavouritesIsZappedInThem() {
        val graph = app.start()
        showPortal(graph)
        runBlocking {
            val channels = graph.channelLists().first { it != null }!!.channels.entries.associate { (channel, details) -> details.name to Delivered(channel, details.name, null) }
            val profile = graph.overlayEditor.await().profile(ProfileStore(graph.database.await(), graph.clock).current().id)
            listOf("Epsilon", "Delta").forEach { profile.addFavourite(channels.getValue(it)) }
        }
        compose.waitUntilAtLeastOneExists(hasText("Favoris"), TIMEOUT_MS)
        repeat(2) { press(Remote.CHANNEL_DOWN) }
        awaitCursor("Epsilon")
        watch()
        awaitLinks(1)
        leaveLive(compose, ::back)
        // On the column of the groups: the channel is one Right away.
        press(Remote.RIGHT)
        awaitCursor("Epsilon")
        press(Remote.DOWN)
        watch()
        awaitLinks(2)
        press(Remote.CHANNEL_UP)
        awaitLinks(3)
        await("Epsilon")
        leaveLive(compose, ::back)
        // On the column of the groups: the channel is one Right away.
        press(Remote.RIGHT)
        awaitCursor("Epsilon")
        press(Remote.DOWN)
        awaitCursor("Delta")
        press(Remote.DOWN)
        awaitCursor("Epsilon")
    }

    private fun holdOk() {
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionCenter, pressDurationMillis = 700) }
        compose.waitForIdle()
    }

    private fun choose(entry: String) {
        holdOk()
        val on = hasTestTag(MENU_CURSOR_TAG) and hasText(entry)
        repeat(9) { if (compose.onAllNodes(on).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN) }
        compose.onNode(on).assertExists()
        press(Remote.OK)
    }

    private suspend fun AppGraph.mine() = overlayEditor.await().profile(ProfileStore(database.await(), clock).current().id)

    @Test
    fun theMenuOfAChannelChangesTheListAndKeepsItsDeliveredName() {
        val graph = app.start()
        val source = showPortal(graph)
        val delta = Channel(source, "1")
        runBlocking { graph.overlayEditor.await().profile(checkNotNull(graph.profile.value).id).correctChannel(Delivered(delta, "Delta"), GroupCorrection.Name("Mine")) }
        awaitCursor("Mine")

        choose("Ajouter aux favoris")
        compose.waitUntilAtLeastOneExists(hasText("Favoris"), TIMEOUT_MS)
        assertEquals(setOf(delta), runBlocking { graph.mine().favourites() })
        assertEquals("Delta", runBlocking { graph.overlayEditor.await().household.channel(delta) }.deliveredName)

        choose("Retirer des favoris")
        compose.waitUntilDoesNotExist(hasText("Favoris"), TIMEOUT_MS)

        val group = runBlocking { graph.mine().createGroup("Soir", "V").group }
        compose.waitUntilAtLeastOneExists(hasText("Soir"), TIMEOUT_MS)
        choose("Ajouter à « Soir »")
        compose.waitUntil(TIMEOUT_MS) { runBlocking { graph.mine().members(group) } == setOf(delta) }
        compose.waitUntilAtLeastOneExists(hasText("Soir") and hasText("1"), TIMEOUT_MS)
        press(Remote.CHANNEL_DOWN)
        choose("Retirer du groupe")
        compose.waitUntil(TIMEOUT_MS) { runBlocking { graph.mine().members(group) }.isEmpty() }
    }

    private fun name(text: String) {
        // Asked once what the channel was given is read.
        compose.waitUntilExactlyOneExists(hasSetTextAction(), TIMEOUT_MS)
        compose.onNode(hasSetTextAction()).performTextReplacement(text)
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.waitForIdle()
    }

    private fun awaitGroups(wanted: Map<String, Set<Channel>>) = compose.waitUntil(TIMEOUT_MS) {
        runBlocking { graph.mine().run { groups().entries.associate { (group, state) -> state.name to members(group) } } } == wanted
    }

    @Test
    fun aGroupIsMadeNamedFilledDeletedAndTakenBackWithTheRemote() {
        graph = app.start()
        val source = showPortal(graph)
        val (delta, epsilon) = listOf("1", "2").map { Channel(source, it) }
        choose("Nouveau groupe avec cette chaîne")
        name("Soir")
        await("Groupe créé : Soir")
        awaitGroups(mapOf("Soir" to setOf(delta)))
        press(Remote.DOWN)
        awaitCursor("Epsilon")
        choose("Ajouter à « Soir »")
        await("Ajouté à « Soir » : Epsilon")
        awaitGroups(mapOf("Soir" to setOf(delta, epsilon)))

        press(Remote.LEFT)
        choose("Nouveau groupe")
        name("Vide")
        awaitCursor("Vide")
        press(Remote.UP)
        awaitCursor("Soir")
        choose("Renommer")
        name("Nuit")
        awaitCursor("Nuit")
        choose("Supprimer « Nuit »")
        await("Groupe supprimé : Nuit")
        awaitGroups(mapOf("Vide" to emptySet()))
        back()
        awaitCursor("Nuit")
        awaitGroups(mapOf("Nuit" to setOf(delta, epsilon), "Vide" to emptySet()))
    }

    @Test
    fun aChannelIsRenamedWithTheRemoteInTheListAndInTheLive() {
        graph = app.start()
        val delta = Channel(showPortal(graph), "1")
        choose("Renommer")
        name("Un")
        awaitCursor("Un")
        assertEquals("Delta", runBlocking { graph.overlayEditor.await().household.channel(delta) }.deliveredName)
        watch()
        await("Un")
        leaveLive(compose, ::back)

        // On the column of the groups: the channel is one Right away.
        press(Remote.RIGHT)
        awaitCursor("Un")
        choose("Renommer")
        compose.waitUntilAtLeastOneExists(hasText("Nom donné par le fournisseur : Delta"), TIMEOUT_MS)
        compose.onNodeWithText("Nom d’origine").performSemanticsAction(SemanticsActions.OnClick)
        awaitCursor("Delta")
    }

    @Test
    fun aFavouriteComesFirstInEachRankingAndTheListStaysOnItsRow() {
        val graph = app.start()
        val source = showPortal(graph)
        press(Remote.DOWN)
        awaitCursor("Epsilon")
        choose("Ajouter aux favoris")
        await("Ajouté aux favoris : Epsilon")
        val lists = runBlocking { graph.channelLists().first { it?.of(ChannelRanking.COUNTRY)?.groups?.first()?.favourites == true }!! }
        ChannelRanking.entries.forEach { ranking ->
            val groups = lists.of(ranking).groups
            assertEquals("$ranking", listOf(Channel(source, "2")), groups.first { it.favourites }.channels)
            assertTrue("$ranking: first", groups.first().favourites)
            assertTrue("$ranking: still in its group", groups.drop(1).any { Channel(source, "2") in it.channels })
        }
        compose.waitUntilAtLeastOneExists(hasText("Favoris"), TIMEOUT_MS)
        // On the row below Delta, not on that of the favourites above it.
        awaitCursor("Epsilon")
        press(Remote.UP)
        awaitCursor("Delta")
        press(Remote.UP)
        awaitCursor("Epsilon")
    }

    @Test
    fun aHiddenChannelLeavesTheListAndTheGuideAndBackBringsItBack() {
        val graph = app.start()
        val source = showPortal(graph)
        choose("Masquer Delta")
        await("Chaîne masquée : Delta")
        assertEquals(setOf<ListItem>(Channel(source, "1")), runBlocking { graph.mine().hidden() })
        assertEquals("Delta", runBlocking { graph.overlayEditor.await().household.channel(Channel(source, "1")) }.deliveredName)
        back()
        await("Annulé")
        awaitCursor("Delta")
        assertEquals(emptySet<ListItem>(), runBlocking { graph.mine().hidden() })

        choose("Masquer Delta")
        awaitCursor("Epsilon")
        // A key: what is told of it names the channel.
        press(Remote.DOWN)
        compose.waitUntilDoesNotExist(hasText("Delta", substring = true), TIMEOUT_MS)
        press(Remote.GUIDE)
        compose.waitUntilAtLeastOneExists(hasTestTag(GUIDE_TAG), TIMEOUT_MS)
        compose.onNodeWithText("Delta", substring = true).assertDoesNotExist()
        compose.waitUntilAtLeastOneExists(hasText("Epsilon", substring = true), TIMEOUT_MS)
    }

    /** Once its last group is hidden, the list has no row: it still leads to what brings them back. */
    @Test
    fun everythingHiddenComesBackFromTheHiddenItems() {
        val graph = app.start()
        showPortal(graph)
        choose("Masquer le groupe « Pays inconnu »")
        await("Pays masqué : Pays inconnu")
        await("Tout est masqué · OK long : éléments masqués · Gauche : menu principal")
        holdOk()
        compose.waitUntilExactlyOneExists(hasTestTag(PANEL_CURSOR_TAG) and hasText("Pays inconnu"), TIMEOUT_MS)
        press(Remote.OK)
        await("Réaffiché : Pays inconnu")
        await("Rien n’est masqué.")
        assertEquals(emptySet<ListItem>(), runBlocking { graph.mine().hidden() })
        back()
        awaitCursor("Delta")
    }

    @Test
    fun aChannelMovedIsWhereItWasPutInTheListAndInTheGuide() {
        showPortal()
        choose("Déplacer dans la liste")
        await("Haut et bas : déplacer la chaîne · OK : valider · Retour : annuler")
        press(Remote.DOWN, Remote.OK)
        await("Nouvel ordre enregistré")
        awaitCursor("Delta")
        // The panels above and beside the rows name the channel too: the lowest name on the left is its row.
        fun isAbove(first: String, second: String) = listOf(first, second)
            .map { name -> compose.onAllNodesWithText(name, substring = true).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.left < 480f }.maxOfOrNull { it.top } ?: return false }
            .let { (one, other) -> one < other }
        assertTrue(isAbove("Epsilon", "Delta"))
        press(Remote.GUIDE)
        compose.waitUntilAtLeastOneExists(hasTestTag(GUIDE_TAG), TIMEOUT_MS)
        compose.waitUntil(TIMEOUT_MS) { isAbove("Epsilon", "Delta") }
    }

    @Test
    fun aBoxWithTheWrongTimeSaysThatNothingWasChanged() {
        app.clock = object : Clock { override fun now() = Instant.fromEpochSeconds(86_400) }
        val graph = app.start()
        showPortal(graph)
        choose("Ajouter aux favoris")
        await("Rien n’a été modifié : la date et l’heure de cet appareil sont fausses.")
        assertEquals(emptySet<Channel>(), runBlocking { graph.mine().favourites() })
    }

    @Test
    fun aDoubleBackStopsTheChannelAndLeavesTheListAlone() {
        showPortal()
        watch()
        awaitLinks(1)
        press(Remote.CHANNEL_UP)
        awaitLinks(2)

        doubleBack()
        awaitCursor("Epsilon")
        compose.onNodeWithTag(PLAYER_TAG).assertDoesNotExist()
        press(Remote.LEFT)
        assertTrue("Left goes to its group, no further", isListShown())

        // To the rail, then out.
        repeat(2) { singleBack() }
        compose.waitUntilExactlyOneExists(hasTestTag(QUIT_DIALOG_TAG), TIMEOUT_MS)
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()
    }

    /** Back goes from the guide and from the search to the rail, and only then asks to leave: no way leads to the form. */
    @Test
    fun backFromTheGuideAndTheSearchLeadsToTheQuestionNeverToTheForm() {
        val graph = app.start()
        showPortal(graph)
        press(Remote.GUIDE)
        compose.waitUntilAtLeastOneExists(hasTestTag(GUIDE_TAG), TIMEOUT_MS)
        // To its groups, then to the rail, which leads to the list.
        doubleBack()
        press(Remote.OK)
        compose.waitUntilDoesNotExist(hasTestTag(GUIDE_TAG), TIMEOUT_MS)
        awaitCursor("Delta")
        compose.onNodeWithTag(QUIT_DIALOG_TAG).assertDoesNotExist()

        press(Remote.LEFT, Remote.LEFT, Remote.DOWN, Remote.DOWN, Remote.DOWN, Remote.OK)
        compose.waitUntilAtLeastOneExists(hasTestTag(SEARCH_TAG), TIMEOUT_MS)
        back()
        compose.waitUntilDoesNotExist(hasTestTag(SEARCH_TAG), TIMEOUT_MS)
        compose.onNodeWithTag(QUIT_DIALOG_TAG).assertDoesNotExist()
        back()
        compose.waitUntilExactlyOneExists(hasTestTag(QUIT_DIALOG_TAG), TIMEOUT_MS)
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()
        compose.onNodeWithTag(GUIDE_TAG).assertDoesNotExist()
    }

    /** The channel stopped by a double Back, the app left from the list: its stream is closed, and none opens after. */
    @Test
    fun leavingAfterADoubleBackLeavesNoStreamOpen() {
        val graph = app.start()
        showPortal(graph)
        watch()
        awaitLinks(1)
        doubleBack()
        awaitCursor("Delta")
        compose.onNodeWithTag(QUIT_DIALOG_TAG).assertDoesNotExist()

        // To its group, then to the rail, then out.
        doubleBack()
        back()
        compose.waitUntilExactlyOneExists(hasTestTag(QUIT_DIALOG_TAG), TIMEOUT_MS)
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Annuler"), TIMEOUT_MS)
        quit()
        compose.waitUntil(TIMEOUT_MS) { activity.get().isFinishing }
        graph.streamGate.awaitClosed()
        assertFalse(graph.inFront.value)
        assertEquals(1, links())
    }

    @Test
    fun theChannelsOfEverySourceAreInTheListAndPlay() {
        val graph = app.start()
        app.serveXtream()
        runBlocking { graph.importer.await().import(add(graph, SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD))) }
        app.servePortal()
        app.answer("/portal.php#create_link", """{"js":{"cmd":"ffmpeg ${app.address("/play")}"}}""")
        runBlocking { graph.importer.await().import(add(graph, SourceEntry.Stalker(app.address("/portal.php"), MAC, ""))) }
        show(graph)
        // The source that was opened comes first, though another one is in the list too.
        awaitCursor("Gamma")
        await("Epsilon")
        press(Remote.CHANNEL_UP, Remote.DOWN)
        while (compose.onAllNodes(hasTestTag(LIST_CURSOR_TAG) and hasText("Epsilon")).fetchSemanticsNodes().isEmpty()) press(Remote.DOWN)
        watch()
        awaitLinks(1)
        await("Epsilon")
    }

    @Test
    fun theRankingChosenIsThatOfTheNextLaunch() {
        val key = AesGcmCipher.sessionKey()
        val graph = app.start(key)
        showPortal(graph)
        press(Remote.LEFT, Remote.UP, Remote.OK)
        await("Thème")
        compose.waitUntil(TIMEOUT_MS) { runBlocking { graph.ranking() } == ChannelRanking.THEME }
        // Over the live too, without a new launch.
        press(Remote.RIGHT, Remote.RIGHT)
        watch()
        leaveLive(compose, ::back)
        assertEquals(ChannelRanking.THEME, shownRanking())
        activity.pause().stop().destroy()

        show(app.start(key))
        awaitCursor("Delta")
        assertEquals(ChannelRanking.THEME, shownRanking())
    }

    /** The first choice waits longer for the database than the second one. */
    @Test
    fun theLastOfTwoRankingsChosenInARowIsKept() {
        val graph = app.start()
        runBlocking { graph.ranking() }
        val first = AtomicBoolean(true)
        app.beforeQuery = { if (first.compareAndSet(true, false)) Thread.sleep(500) }
        val choices = listOf(graph.chooseRanking(ChannelRanking.THEME), graph.chooseRanking(ChannelRanking.COUNTRY_THEME))
        runBlocking { choices.joinAll() }
        assertEquals(ChannelRanking.COUNTRY_THEME, runBlocking { graph.ranking() })
    }

    /** The ranking is named above the groups. */
    private fun shownRanking(): ChannelRanking {
        val texts = compose.onAllNodes(hasText("Classer", substring = true)).fetchSemanticsNodes()
            .flatMap { node -> node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } }
        return if ("Thème" in texts) ChannelRanking.THEME else ChannelRanking.COUNTRY
    }

    // --- the database is slow to answer

    /** Holds the read of the list from then on, as an import that writes does. */
    private fun holdLists(): AtomicInteger {
        val asked = AtomicInteger()
        app.beforeQuery = { sql ->
            if ("JOIN effective_channel " in sql) {
                asked.incrementAndGet()
                release.await(HANG_GUARD_MS, TimeUnit.MILLISECONDS)
            }
        }
        return asked
    }

    @Test
    fun theListShownStaysAndAnswersWhileTheNextOneIsRead() {
        val graph = app.start()
        val id = showPortal(graph)
        val asked = holdLists()
        runBlocking {
            graph.overlayEditor.await().profile(checkNotNull(graph.profile.value).id).correctChannel(Delivered(Channel(id, "1"), "Delta"), GroupCorrection.Name("Delta HD"))
        }
        compose.waitUntil(TIMEOUT_MS) { asked.get() > 0 }

        awaitCursor("Delta")
        press(Remote.DOWN)
        awaitCursor("Epsilon")
        press(Remote.UP)
        watch()
        compose.onNodeWithTag(PLAYER_TAG).assertIsFocused()
        // Its guide waits for the same read: the name is above, not yet the title.
        await("DELTA")
        leaveLive(compose, ::back)
        // On the column of the groups: the channel is one Right away.
        press(Remote.RIGHT)
        awaitCursor("Delta")

        release.countDown()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText("Delta HD")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun aListNotReadYetIsWaitedForAndBackAsksToLeave() {
        val graph = app.start()
        app.serveList()
        runBlocking { graph.importer.await().import(add(graph, SourceEntry.M3u(app.address("/list.m3u")))) }
        val asked = holdLists()
        show(graph)

        await("Préparation de la liste des chaînes…")
        compose.waitUntil(TIMEOUT_MS) { asked.get() > 0 }
        compose.onNodeWithText("Préparation de la liste des chaînes…").assertIsDisplayed()
        press(Remote.OK, Remote.DOWN, Remote.LEFT)
        compose.onNodeWithText("Préparation de la liste des chaînes…").assertIsDisplayed()

        back()
        compose.waitUntilExactlyOneExists(hasTestTag(QUIT_DIALOG_TAG), TIMEOUT_MS)
        compose.onNodeWithTag(ADDRESS_FIELD_TAG).assertDoesNotExist()
    }

    /** What the database was busy with stops with the app: nothing runs once it is left. */
    @Test
    fun aListNotReadYetIsLeftWithTheApp() {
        val graph = app.start()
        app.serveList()
        runBlocking { graph.importer.await().import(add(graph, SourceEntry.M3u(app.address("/list.m3u")))) }
        holdLists()
        show(graph)
        await("Préparation de la liste des chaînes…")

        back()
        compose.waitUntilExactlyOneExists(isFocused() and hasText("Annuler"), TIMEOUT_MS)
        quit()
        compose.waitUntil(TIMEOUT_MS) { activity.get().isFinishing }
        assertFalse(graph.inFront.value)
    }

    @Test
    fun aListReadAtLastTakesThePlaceOfTheWait() {
        val graph = app.start()
        app.serveList()
        runBlocking { graph.importer.await().import(add(graph, SourceEntry.M3u(app.address("/list.m3u")))) }
        holdLists()
        show(graph)
        await("Préparation de la liste des chaînes…")

        release.countDown()
        awaitCursor("Alpha")
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
    }
}

/** The name of the group of the channels watched last. */
private const val RECENT = "Récent"
