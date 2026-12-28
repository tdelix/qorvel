package io.github.zimbrel.qorvel.tv.vault

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetwork

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class NetworkChangesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val callbacks get() = shadowOf(context.getSystemService(ConnectivityManager::class.java)).networkCallbacks

    private fun goOnWith(network: Network) = callbacks.toList().forEach { it.onAvailable(network) }

    @Test
    fun anotherNetworkIsToldOnceEvenWhenItCameWhileNobodyListened() = runTest(UnconfinedTestDispatcher()) {
        val (home, away) = listOf(ShadowNetwork.newInstance(1), ShadowNetwork.newInstance(2))
        val changes = networkChanges(context)
        var told = 0
        val first = launch { changes.collect { told++ } }
        goOnWith(home)
        goOnWith(home)
        assertEquals("the one it is on is no change", 0, told)
        goOnWith(away)
        assertEquals(1, told)
        first.cancel()
        assertEquals("nobody listens any more", 0, callbacks.size)

        val second = launch { changes.collect { told++ } }
        goOnWith(away)
        assertEquals(1, told)
        second.cancel()
        val third = launch { changes.collect { told++ } }
        goOnWith(home)
        assertEquals(2, told)
        third.cancel()
    }
}
