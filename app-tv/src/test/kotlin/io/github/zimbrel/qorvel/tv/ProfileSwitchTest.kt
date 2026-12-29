package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.tv.channels.CHANNEL_LIST_TAG
import io.github.zimbrel.qorvel.tv.channels.LIST_GROUPS_TAG
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The profiles with the remote alone, over the whole app. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class ProfileSwitchTest : ProfilesAppTest() {

    @Test
    fun aProfileIsAddedRenamedAndChosenWithTheRemote() {
        graph = app.start()
        showPortal()
        openProfiles("Profil principal")
        press(Remote.DOWN)
        awaitFocus("Ajouter un profil")
        press(Remote.OK)
        type("  ")
        await("Écrivez un nom.")
        type(" Léa ")
        awaitFocus("Ajouter un profil")
        await("Léa")
        press(Remote.UP)
        awaitFocus("Léa")
        press(Remote.RIGHT)
        awaitFocus("Modifier")
        press(Remote.OK)
        awaitFocus("Renommer")
        press(Remote.OK)
        type("Zoé")
        await("Zoé")
        press(Remote.LEFT)
        awaitFocus("Zoé")
        press(Remote.OK)

        awaitCursor("Delta")
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.onNodeWithTag(CHANNEL_LIST_TAG).assertIsFocused()
        assertEquals("Zoé", graph.profile.value?.name)
        openProfiles("Zoé")
        compose.onNode(hasContentDescription("Profil, Zoé, 1 sur 6")).assertExists()
        // The one already in use: nothing is made again.
        press(Remote.OK)
        compose.onNode(isDialog()).assertDoesNotExist()
        awaitFocus("Zoé")
    }

    /** The first OK shows them, the second one changes: the remote is on the one after that in use. */
    @Test
    fun aProfileIsChangedInTwoPressesOnItsName() {
        graph = app.start()
        showPortal()
        val second = create("Léa")
        openCards("Profil principal")
        awaitFocus("Léa")
        // Its keys are told where the menu told its own.
        compose.onNode(hasText("OK : changer de profil", substring = true)).assertExists()
        compose.onNode(hasText("OK : ouvrir", substring = true)).assertDoesNotExist()
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.id == second }
        awaitNoDialog()
        awaitCursor("Delta")
    }

    /** From its cards as from anywhere else, and a wrong PIN changes nothing. */
    @Test
    fun aChildIsNotLeftFromTheCardsWithoutItsPin() {
        graph = app.start()
        showPortal()
        val main = inUse()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
        openCards("Léa")
        awaitFocus("Profil principal")
        press(Remote.OK)
        awaitPin()
        pin("0000")
        await("Ce n’est pas le bon code.")
        assertEquals(child, inUse())
        leaveAndComeBack()
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
        press(Remote.OK)
        awaitPin()
        pin(CODE)
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.id == main }
        awaitNoDialog()
        awaitCursor("Delta")
    }

    /** The one in use closes them, and nothing is made again. */
    @Test
    fun theCardOfTheOneInUseClosesTheCards() {
        graph = app.start()
        showPortal()
        create("Léa")
        openCards("Profil principal")
        press(Remote.UP)
        awaitFocus("En cours")
        press(Remote.OK)
        awaitNoDialog()
        awaitFocus("Profil principal")
        assertEquals("@default", graph.profile.value?.name)
    }

    @Test
    fun theProfilePutUnderItsTranslatedNameKeepsItUntilAnotherIsTyped() {
        graph = app.start()
        showPortal()
        openProfiles("Profil principal")
        press(Remote.RIGHT, Remote.OK, Remote.OK)
        compose.onNode(hasSetTextAction()).performImeAction()
        awaitFocus("Modifier")
        assertEquals("@default", graph.profile.value?.name)
        press(Remote.OK, Remote.OK)
        type("Parents")
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.name == "Parents" }
    }

    /** In the column of the groups, open while it is read. */
    private fun awaitFavourites(shown: Boolean) {
        compose.waitUntilExactlyOneExists(isFocused() and hasTestTag(CHANNEL_LIST_TAG), TIMEOUT_MS)
        press(Remote.LEFT)
        compose.waitUntilExactlyOneExists(hasTestTag(LIST_GROUPS_TAG), TIMEOUT_MS)
        val favourites = hasText("Favoris") and hasAnyAncestor(hasTestTag(LIST_GROUPS_TAG))
        if (shown) compose.waitUntilExactlyOneExists(favourites, TIMEOUT_MS) else compose.waitUntilDoesNotExist(favourites, TIMEOUT_MS)
        press(Remote.RIGHT)
    }

    @Test
    fun eachProfileHasItsListItsRankingAndItsLanguages() {
        val key = AesGcmCipher.sessionKey()
        graph = app.start(key)
        showPortal()
        val main = inUse()
        val second = create("Léa")
        runBlocking {
            of(main).addFavourite(Delivered(Channel(source, "2"), "Epsilon", null))
            graph.chooseRanking(ChannelRanking.THEME).join()
            ProfileStore(graph.database.await(), graph.clock).run { setUiLanguage(second, "de"); setTrackLanguages(second, listOf("es"), listOf("nl")) }
        }
        awaitFavourites(shown = true)

        use("Léa")
        awaitCursor("Delta")
        awaitFavourites(shown = false)
        assertEquals(ChannelRanking.COUNTRY, runBlocking { graph.ranking() })
        assertEquals("de", graph.language.tag.value)
        toTheRail()
        await("Suchen")
        assertEquals(listOf("es") to listOf("nl"), graph.trackLanguages().run { audio to subtitles })
        runBlocking { graph.chooseRanking(ChannelRanking.COUNTRY_THEME).join() }
        close()

        // The choice outlives the app.
        graph = app.start(key)
        show()
        awaitCursor("Delta")
        assertEquals(second, inUse())
        assertEquals("de", graph.language.tag.value)
        awaitFavourites(shown = false)
        assertEquals(listOf(ChannelRanking.THEME, ChannelRanking.COUNTRY_THEME), runBlocking { listOf(main, second).map { of(it).layout().ranking } })

        openCards("Léa")
        press(Remote.OK)
        awaitFavourites(shown = true)
        assertEquals(main, inUse())
        assertEquals(null, graph.language.tag.value)
    }

    /** Asked for just before the profile changes, as by a screen that does not wait. */
    @Test
    fun whatWasAskedForTheFormerProfileIsItsOwn() {
        graph = app.start()
        val (main, second) = inUse() to create("Léa")
        runBlocking {
            graph.overlayEditor.await()
            graph.chooseRanking(ChannelRanking.THEME)
            assertTrue(graph.useProfile(second).await())
            assertEquals(listOf(ChannelRanking.THEME, null), listOf(main, second).map { of(it).layout().ranking })
            assertFalse(graph.useProfile("gone").await())
            assertEquals(second, graph.profile.value?.id)
        }
    }

    /** The choice of the next profile is stored, then it cannot be read: the screens stay on the former one. */
    @Test
    fun aLanguageIsThatOfTheProfileOnTheScreenWhenAChangeFailedHalfWay() {
        graph = app.start()
        val (main, second) = inUse() to create("Léa")
        runBlocking {
            app.failOnceTheProfileIsStored()
            assertFalse(graph.useProfile(second).await())
            app.beforeQuery = {}
            assertEquals(main, graph.profile.value?.id)

            assertEquals(SettingEnd.DONE, graph.chooseLanguage("de").await())
            val store = ProfileStore(graph.database.await(), graph.clock)
            assertEquals(second, store.current().id)
            assertEquals(listOf("de", null), listOf(main, second).map { id -> store.all().first { it.id == id }.uiLanguage })
        }
    }

    @Test
    fun theChannelStopsWithItsProfileAndItsLastTimeIsItsOwn() {
        graph = app.start()
        showPortal()
        val (main, second) = inUse() to create("Léa")
        watchFullScreen { press(Remote.OK) }
        compose.onNodeWithTag(PLAYER_TAG).assertExists()
        val watching = graph.sourceFlow.state.value as SourceState.Watching
        val watched = liveSource(graph, watching, graph.shortGuides(watching.playbacks), checkNotNull(graph.profile.value)).watched
        leaveLive(compose, ::back)
        assertTrue(graph.priority.isPlaying)
        // From the column of the groups to the channel, where the way to the profiles is counted from.
        press(Remote.RIGHT)

        use("Léa")
        compose.onNodeWithTag(PLAYER_TAG).assertDoesNotExist()
        assertFalse(graph.priority.isPlaying)
        // It ends once the screen is left, and tells it then.
        watched.add(Channel(source, "1"), 9.seconds)
        runBlocking {
            graph.latestWatched(main).first { it == listOf(Channel(source, "1")) }
            assertEquals(emptyList<Channel>(), graph.latestWatched(second).first())
        }
    }
}
