package io.github.zimbrel.qorvel.mobile

import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import android.os.Looper
import android.provider.Settings
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.Viewing
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine
import io.github.zimbrel.qorvel.tv.vault.IS_VAULT_OFFERED
import kotlin.time.Instant
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the vault of the household adds to the app of the phone: nothing as long as it is not offered. Fictive values only. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class HouseholdOnThePhoneTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val scope = MainScope()
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                // The stream is awaited without an end.
                if (request.url.encodedPath == "/list.m3u") MockResponse(body = "#EXTM3U\n#EXTINF:-1,Channel 1\n${url("/1.ts")}\n") else MockResponse.Builder().onResponseStart(SocketEffect.Stall).build()
        }
    }
    private val key = object : DeviceKey {
        private var stored: VaultCipher? = null
        override fun existing(): VaultCipher? = stored
        override fun create(): VaultCipher = AesGcmCipher.sessionKey().also { stored = it }
    }
    private var graph: MobileGraph? = null

    @After
    fun stop() {
        graph?.inFront(false)
        graph?.data?.close()
        scope.cancel()
        server.close()
    }

    /** Whether an opening was told to the exchange while a channel is awaited. */
    private fun tellsOpenings(offersVault: Boolean): Boolean {
        server.start()
        val graph = MobileGraph(
            application, Instant.fromEpochSeconds(0), deviceKey = key, scope = scope,
            engineIn = { context, okHttp, data -> Media3PlaybackEngine(context, okHttp, "QorveL", data.streamGate) }, offersVault = offersVault,
        )
        this.graph = graph
        graph.inFront(true)
        val channels = runBlocking {
            graph.data.importer.await().import(graph.data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/list.m3u").toString())))
            graph.data.liveGroups().first { groups -> groups?.any { it.channels.isNotEmpty() } == true }!!.first { it.channels.isNotEmpty() }.channels.map { it.channel }
        }
        var wasTold = false
        scope.launch { graph.data.priority.viewing.first { it == Viewing.OPENING }; wasTold = true }
        graph.watch(channels[0], channels)
        repeat(60) { if (!wasTold) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(50) } }
        return wasTold
    }

    @Test
    fun theExchangeGivesWayToTheChannelThatOpens() = assertTrue(tellsOpenings(offersVault = true))

    @Test
    fun nothingIsToldAsLongAsNoVaultIsOffered() = assertFalse(tellsOpenings(offersVault = IS_VAULT_OFFERED))

    @Test
    fun theOthersSetOnlyWhatThisPhoneHas() {
        fun settable(updatesItself: Boolean) = settableFromElsewhere(application, "1.0", updatesItself).settings.map { it.key }.toSet()
        val ofAll = setOf("render_setting", "engine", "idle_stop_hours")
        assertEquals(ofAll + "update_channel", settable(updatesItself = true))
        shadowOf(application.packageManager).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, true)
        assertEquals(ofAll + "small_window", settable(updatesItself = false))
    }

    @Test
    fun theOthersSeeTheNameItsOwnerGaveItOrItsModel() {
        assertEquals(DeviceDescription(Build.MODEL, "android"), seenInHousehold(application))
        Settings.Global.putString(application.contentResolver, "device_name", " ")
        assertEquals(DeviceDescription(Build.MODEL, "android"), seenInHousehold(application))
        Settings.Global.putString(application.contentResolver, "device_name", "Phone of the tests")
        assertEquals(DeviceDescription("Phone of the tests", "android"), seenInHousehold(application))
    }
}
