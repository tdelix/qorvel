package io.github.zimbrel.qorvel.tv

import android.content.Context
import android.database.sqlite.SQLiteDiskIOException
import androidx.test.core.app.ApplicationProvider
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.DeviceKey
import io.github.zimbrel.qorvel.core.secret.VaultCipher
import io.github.zimbrel.qorvel.tv.sources.CountingDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** The overlay and its clock as the app assembles them. */
@RunWith(RobolectricTestRunner::class)
class AppGraphOverlayTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val graphs = mutableListOf<AppGraph>()
    private val io = CountingDispatcher(Dispatchers.IO)

    @After
    fun closeGraphs() {
        graphs.forEach { it.close() }
        io.awaitIdle()
    }

    private fun graph(time: Instant, key: VaultCipher? = null, openDriver: (DriverFactory) -> SqlDriver = DriverFactory::createDriver): AppGraph {
        val clock = object : Clock {
            override fun now() = time
        }
        val deviceKey = object : DeviceKey {
            override fun existing() = key ?: error("keystore unavailable")
            override fun create() = key ?: error("keystore unavailable")
        }
        return AppGraph(
            context, io, clock, BUILD, "overlay-graph.db", openDriver, deviceKey = deviceKey, refreshTasks = { _, _ -> NoRefreshTasks },
        ).also(graphs::add)
    }

    private suspend fun AppGraph.rename(name: String): HlcResult =
        overlay.await().write("record", mapOf("name" to OverlayValue.Text(name)))

    private suspend fun AppGraph.name() = overlay.await().read("record")["name"]?.value

    private fun HlcResult.hlc(): Hlc = (this as HlcResult.Issued).hlc

    @Test
    fun aBoxWhoseClockIsBeforeTheBuildWritesNothing() = runBlocking {
        val graph = graph(BUILD - 1.days)

        assertTrue(graph.rename("a") is HlcResult.ClockBeforeBuild)

        assertEquals(null, graph.name())
    }

    @Test
    fun theNextLaunchIsTheSameDeviceAndWritesLaterEvenWithItsClockBack() = runBlocking {
        val first = graph(BUILD + 2.days).rename("first").hlc()

        val next = graph(BUILD + 1.days)
        assertEquals(OverlayValue.Text("first"), next.name())
        val second = next.rename("second").hlc()

        assertTrue("$second after $first", second > first)
        assertEquals(first.deviceId, second.deviceId)
        assertEquals(OverlayValue.Text("second"), next.name())
    }

    @Test
    fun theOverlayFollowsADatabaseThatOpensAtTheSecondTry() = runBlocking {
        var failures = 1
        val graph = graph(BUILD + 1.days) { if (failures-- > 0) throw SQLiteDiskIOException("fictive") else it.createDriver() }
        assertTrue(runCatching { graph.rename("a") }.isFailure)

        graph.rename("b").hlc()

        assertEquals(OverlayValue.Text("b"), graph.name())
    }

    /** Two clocks would issue one value twice: two additions with the same tag. */
    @Test
    fun theFieldsAndTheSetsShareOneClock() = runBlocking {
        val graph = graph(BUILD + 1.days)

        val issued = List(3) { listOf(graph.rename("$it").hlc(), graph.overlaySets.await().add("favourites", listOf("$it")).hlc()) }.flatten()

        assertEquals(issued.distinct().sorted(), issued)
    }

    @Test
    fun theGesturesShareThatClockAndHoldAtTheNextLaunch() = runBlocking {
        val graph = graph(BUILD + 1.days)
        val before = graph.rename("a").hlc()
        val hidden = graph.overlayEditor.await().profile("profile").hide(Country("BE")).hlc()
        val after = graph.rename("b").hlc()
        assertEquals(listOf(before, hidden, after).distinct().sorted(), listOf(before, hidden, after))

        assertEquals(setOf(Country("BE")), graph(BUILD + 1.days).overlayEditor.await().profile("profile").hidden())
    }

    @Test
    fun aRemovalHoldsAtTheNextLaunch() = runBlocking {
        val first = graph(BUILD + 1.days).overlaySets.await()
        first.add("favourites", listOf("one", "two")).hlc()
        first.remove("favourites", listOf("one")).hlc()

        assertEquals(setOf("two"), graph(BUILD + 1.days).overlaySets.await().read("favourites"))
    }

    /** A former version wrote it in clear. Under a key that ends with the app, encrypting it would lose it. */
    @Test
    fun aLogoStoredInClearIsEncryptedOnceTheKeyOfTheVaultIsKept() = runBlocking {
        suspend fun AppGraph.row() = database.await().overlayFieldQueries.selectField("record", "logo").executeAsOne()
        val logo = mapOf("logo" to OverlayValue.Text("http://a.invalid"))
        graph(BUILD + 1.days).database.await().overlayFieldQueries
            .replace("record", "logo", "http://a.invalid", null, 1L, 0L, "device", null, null)

        val withoutKey = graph(BUILD + 1.days)
        assertEquals(logo, withoutKey.overlay.await().read("record").mapValues { it.value.value })
        assertEquals("http://a.invalid", withoutKey.row().value_text)

        val withKey = graph(BUILD + 1.days, AesGcmCipher.sessionKey())
        assertEquals(logo, withKey.overlay.await().read("record").mapValues { it.value.value })
        assertNull(withKey.row().value_text)
    }

    private companion object {
        val BUILD = Instant.fromEpochSeconds(1_797_000_000)
    }
}
