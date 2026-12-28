package io.github.zimbrel.qorvel.mobile

import android.content.Intent
import io.github.zimbrel.qorvel.core.update.UpdateCheck
import io.github.zimbrel.qorvel.tv.update.FakeInstaller
import io.github.zimbrel.qorvel.tv.update.FakePermission
import io.github.zimbrel.qorvel.tv.update.FakeUpdateFiles
import io.github.zimbrel.qorvel.tv.update.InstallOutcome
import io.github.zimbrel.qorvel.tv.update.OFFER
import io.github.zimbrel.qorvel.tv.update.UpdateFlow
import io.github.zimbrel.qorvel.tv.update.UpdateState
import io.github.zimbrel.qorvel.tv.update.verified
import kotlin.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** When the messages of the update show: they never come over what plays, unless they are asked for, and one that is there stays until it is answered. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class MobileUpdatesTest {
    private val playing = MutableStateFlow(false)
    private val permission = FakePermission()
    private val installer = FakeInstaller(InstallOutcome.CANCELLED)

    private fun TestScope.updates() = UpdateFlow(backgroundScope, FakeUpdateFiles(verified()), installer, permission, { Duration.ZERO }) { UpdateCheck.Offer(OFFER) }
        .let { MobileUpdates(it, backgroundScope, playing::value, playing) }

    /** In front, the version found. */
    private fun TestScope.found() = updates().also {
        it.comesInFront()
        it.flow.opened()
        runCurrent()
        assertEquals(UpdateState.Offered(OFFER), it.flow.state.value)
    }

    @Test
    fun aVersionFoundWhileNothingPlaysIsOfferedAtOnceAndAnsweredOnce() = runTest {
        val updates = found()
        assertTrue(updates.isShown.value)
        updates.flow.dismiss()
        runCurrent()
        assertFalse(updates.isShown.value)
    }

    @Test
    fun oneFoundWhileSomethingPlaysWaitsForItsEnd() = runTest {
        playing.value = true
        val updates = found()
        assertFalse(updates.isShown.value)
        playing.value = false
        runCurrent()
        assertTrue(updates.isShown.value)
    }

    /** Before the app is said to be in front: the channel it opens on is asked for by the screens, which look first. */
    @Test
    fun atTheReturnItIsThereBeforeAnythingPlays() = runTest {
        playing.value = true
        val updates = found()
        playing.value = false
        updates.comesInFront()
        assertTrue(updates.isShown.value)
    }

    @Test
    fun aReturnToWhatPlaysOffersNothing() = runTest {
        playing.value = true
        val updates = found()
        updates.comesInFront()
        runCurrent()
        assertFalse(updates.isShown.value)
    }

    @Test
    fun askedForItComesOverWhatPlaysAndStaysToTheEndOfItsSteps() = runTest {
        playing.value = true
        permission.allowed = false
        permission.settings = Intent("settings")
        val updates = found()
        updates.show()
        assertTrue(updates.isShown.value)
        updates.flow.install()
        runCurrent()
        assertTrue("the permission", updates.isShown.value && updates.flow.state.value is UpdateState.NeedsPermission)
        permission.allowed = true
        updates.flow.permissionReturned()
        runCurrent()
        assertTrue("what came of it", updates.isShown.value && updates.flow.state.value == UpdateState.NotInstalled(cancelled = true))
        updates.flow.dismiss()
        runCurrent()
        assertFalse(updates.isShown.value)
    }

    @Test
    fun withNothingToSayNothingIsShownEvenAskedFor() = runTest {
        val updates = updates()
        updates.comesInFront()
        updates.show()
        runCurrent()
        assertFalse(updates.isShown.value)
    }
}
