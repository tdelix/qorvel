package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A profile is deleted with the remote alone, over the whole app. Fictive values only. */
class ProfileDeletionTest : ProfilesAppTest() {

    private fun names() = runBlocking { graph.profiles().first().map { it.name } }

    private fun awaitNames(vararg names: String) = compose.waitUntil(TIMEOUT_MS) { names() == names.toList() }

    /** From the button beside a profile. */
    private fun askToDelete() {
        awaitFocus("Modifier")
        press(Remote.OK)
        awaitFocus("Renommer")
        downTo("Supprimer")
        press(Remote.OK)
    }

    @Test
    fun anotherProfileIsDeletedOnceItIsConfirmed() {
        graph = app.start()
        showPortal()
        create("Léa")
        openProfiles("Profil principal")
        press(Remote.DOWN, Remote.RIGHT)
        askToDelete()
        await("Supprimer « Léa » ?")
        awaitFocus("Annuler")
        press(Remote.OK)
        awaitFocus("Modifier")
        assertEquals(listOf("@default", "Léa"), names())

        askToDelete()
        awaitFocus("Annuler")
        press(Remote.RIGHT)
        awaitFocus("Supprimer")
        press(Remote.OK)
        awaitNames("@default")
        awaitFocus("Profil principal")
        // The last one cannot be.
        press(Remote.RIGHT, Remote.OK)
        awaitFocus("Renommer")
        compose.onNode(hasText("Supprimer")).assertDoesNotExist()
    }

    /** Its list goes first. */
    @Test
    fun theProfileInUseLeavesItsScreensAndTheOldestTakesItsPlace() {
        graph = app.start()
        showPortal()
        val main = inUse()
        val second = create("Léa")
        use("Léa")
        runBlocking { of(second).hide(Delivered(Channel(source, "1"), "Delta", null)) }
        awaitCursor("Epsilon")
        openProfiles("Léa")
        press(Remote.RIGHT)
        askToDelete()
        awaitFocus("Annuler")
        press(Remote.RIGHT, Remote.OK)

        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.id == main }
        awaitNoDialog()
        awaitCursor("Delta")
        assertEquals(listOf("@default"), names())
        assertTrue(runBlocking { of(second).hidden() }.isEmpty())
        assertFalse("the last one", runBlocking { graph.deleteProfile(main).await() })
    }

    @Test
    fun aChildsProfileIsDeletedWithItsPinAlone() {
        graph = app.start()
        showPortal()
        child()
        openProfiles("Profil principal")
        press(Remote.DOWN, Remote.RIGHT)
        askToDelete()
        awaitPin()
        await("Code PIN de « Léa »")
        pin("0000")
        await("Ce n’est pas le bon code.")
        assertEquals(2, names().size)
        pin(CODE)
        await("Supprimer « Léa » ?")
        // Whoever comes back would only have to press OK.
        leaveAndComeBack()
        compose.onNode(hasText("Supprimer « Léa » ?")).assertDoesNotExist()

        askToDelete()
        awaitPin()
        pin(CODE)
        awaitFocus("Annuler")
        press(Remote.RIGHT, Remote.OK)
        awaitNames("@default")
    }

    /** Whoever finds the remote is not to delete it. */
    @Test
    fun theProfileInUseAsksForItsPinWhenItHasOne() {
        graph = app.start()
        showPortal()
        val main = inUse()
        val second = create("Léa")
        use("Léa")
        runBlocking { checkNotNull(graph.createPin(second, Pin.of(CODE)!!).await()) }
        openProfiles("Léa")
        press(Remote.RIGHT)
        askToDelete()
        awaitPin()
        await("Code PIN de ce profil")
        assertFalse(runBlocking { graph.deleteProfile(second).await() })
        pin(CODE)
        awaitFocus("Annuler")
        press(Remote.RIGHT, Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { graph.profile.value?.id == main }
        assertEquals(listOf("@default"), names())
    }

    /** Nobody would be left to look after the child's. */
    @Test
    fun theLastAdultsProfileIsNotOfferedToBeDeleted() {
        graph = app.start()
        showPortal()
        val main = inUse()
        child()
        openProfiles("Profil principal")
        press(Remote.RIGHT, Remote.OK)
        awaitFocus("Renommer")
        compose.onNode(hasText("Supprimer")).assertDoesNotExist()
        assertFalse(runBlocking { graph.deleteProfile(main).await() })
    }

    /** That of the one in use, to change anything, then that of the one to delete. */
    @Test
    fun fromAChildsProfileAnotherOneNeedsBothPins() {
        graph = app.start()
        showPortal()
        child("Léa")
        runBlocking { assertTrue(graph.createProfile("Zoé", Pin.of("1234")).await().isMade) }
        use("Léa")
        openProfiles("Léa")
        press(Remote.DOWN, Remote.RIGHT)
        askToDelete()
        awaitPin()
        await("Code PIN de ce profil")
        pin(CODE)
        await("Code PIN de « Zoé »")
        pin("1234")
        awaitFocus("Annuler")
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).assertDoesNotExist()
        press(Remote.RIGHT, Remote.OK)
        awaitNames("@default", "Léa")
    }
}
