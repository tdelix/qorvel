package io.github.zimbrel.qorvel.tv.live

import android.database.sqlite.SQLiteDiskIOException
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.RenderersFactory
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderLevelStore
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.NoRefreshTasks
import io.github.zimbrel.qorvel.tv.SecondGraphContext
import io.github.zimbrel.qorvel.tv.player.media3.LightRenderersFactory
import io.github.zimbrel.qorvel.tv.player.media3.RealPacePlayers
import io.github.zimbrel.qorvel.tv.sources.CountingDispatcher
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.ui.language.TrackLanguages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Clock
import kotlin.time.Instant

/** The engine of the live screen, as the app makes it for the profile in use. */
@OptIn(UnstableApi::class)
@Config(qualifiers = "fr-rBE")
@RunWith(RobolectricTestRunner::class)
class LiveEngineTest {

    @get:Rule
    val app = SourceTestApp()

    @Test
    fun withoutAChoiceTheAudioIsInTheLanguageOfTheInterfaceThenOfTheDevice() {
        val graph = app.start()
        runBlocking { graph.database.await() }
        assertEquals(TrackLanguages(audio = listOf("fr-BE"), subtitles = null), graph.trackLanguages())

        runBlocking { graph.chooseLanguage("nl").await() }
        assertEquals(TrackLanguages(audio = listOf("nl", "fr-BE"), subtitles = null), graph.trackLanguages())

        runBlocking { graph.chooseLanguage("fr-BE").await() }
        assertEquals(TrackLanguages(audio = listOf("fr-BE"), subtitles = null), graph.trackLanguages())
        graph.withPlayer { player ->
            assertEquals(listOf("fr-be"), player.trackSelectionParameters.preferredAudioLanguages)
            assertTrue(player.trackSelectionParameters.usePreferredTextLanguagesAndRoleFlagsFromCaptioningManager)
        }
    }

    @Test
    fun whatTheProfileChoseGoesBeforeAnyStreamIsPrepared() {
        val graph = app.start()
        runBlocking {
            val profiles = ProfileStore(graph.database.await(), graph.clock)
            profiles.setTrackLanguages(profiles.current().id, audio = listOf("nl", "en"), subtitles = listOf("de"))
            graph.chooseLanguage("es").await()
        }

        assertEquals(TrackLanguages(audio = listOf("nl", "en"), subtitles = listOf("de")), graph.trackLanguages())
        graph.withPlayer { player ->
            assertEquals(listOf("nl", "en"), player.trackSelectionParameters.preferredAudioLanguages)
            assertEquals(listOf("de"), player.trackSelectionParameters.preferredTextLanguages)
            assertFalse(player.trackSelectionParameters.usePreferredTextLanguagesAndRoleFlagsFromCaptioningManager)
        }
    }

    @Test
    fun aProfileThatWantsNoLanguageGetsNone() {
        val graph = app.start()
        runBlocking {
            val profiles = ProfileStore(graph.database.await(), graph.clock)
            profiles.setTrackLanguages(profiles.current().id, audio = emptyList(), subtitles = emptyList())
            graph.chooseLanguage(null).await()
        }
        assertEquals(TrackLanguages(audio = emptyList(), subtitles = emptyList()), graph.trackLanguages())
    }

    @Test
    fun theLevelOfTheDeviceIsKnownToTheDecodersBeforeAnyStreamIsAskedFor() {
        val graph = app.start()
        graph.who.answered()
        val store = runBlocking { RenderLevelStore(DeviceSettingStore(graph.database.await(), graph.clock), Dispatchers.IO) }
        val renderers = graph.renderers()
        assertFalse(renderers.isLight())

        runBlocking {
            store.saveMeasuredLevel(RenderLevel.LIGHT)
            graph.beforePlaying()
        }
        assertTrue(renderers.isLight())

        // Read again by the screens, as when the user changes it.
        runBlocking {
            store.saveSetting(RenderSetting.RICH)
            graph.renderLevel()
        }
        assertFalse(renderers.isLight())
    }

    /** The middle level then stands for the one of the device, until that one is read. */
    @Test
    fun aLevelThatCouldNotBeReadIsAskedForAgain() {
        var failures = 1
        val io = CountingDispatcher(Dispatchers.IO)
        val graph = AppGraph(
            SecondGraphContext(), io, Clock.System, Instant.fromEpochSeconds(0), "light-level.db",
            openDriver = { if (failures-- > 0) throw SQLiteDiskIOException("fictive") else it.createDriver() },
            refreshTasks = { _, _ -> NoRefreshTasks },
        )
        // No screen is there to ask who watches, and nothing plays until it is known.
        graph.who.answered()
        runBlocking { graph.beforePlaying() }
        assertNull(graph.lastRenderLevel)

        runBlocking { graph.beforePlaying() }
        assertEquals(RenderLevel.STANDARD, graph.lastRenderLevel)
        graph.close()
        io.awaitIdle()
    }

    @Test
    fun itsPlayerStartsAsALiveChannelShould() {
        val graph = app.start()
        runBlocking { graph.database.await() }
        assertTrue(graph.loadControl().starts(loadedMs = LIVE_START_MS))
    }

    /** What is kept ahead is in the memory of the app, of which such a device has little: a heavy film would take all of it. */
    @Test
    fun aLightDeviceKeepsAHeavyStreamWithinItsMemory() {
        val graph = app.start()
        graph.drawAt(RenderSetting.LIGHT)
        val loadControl = graph.loadControl()

        loadControl.open()
        loadControl.load(LIGHT_BYTES - PIECE_BYTES)
        assertTrue("room is left", loadControl.loadsMore(loadedMs = 10_000))
        loadControl.load(PIECE_BYTES)
        assertFalse("64 MiB are kept, 50 s are not", loadControl.loadsMore(loadedMs = 10_000))

        loadControl.open()
        assertTrue(loadControl.loadsMore(loadedMs = 49_999))
        assertFalse("50 s are kept, 64 MiB are not", loadControl.loadsMore(loadedMs = 50_000))
    }

    @Test
    fun theOtherDevicesKeepAsMuchAsEver() {
        val graph = app.start()
        listOf(RenderSetting.STANDARD, RenderSetting.RICH).forEach { level ->
            graph.drawAt(level)
            val loadControl = graph.loadControl()

            loadControl.open()
            loadControl.load(USUAL_BYTES - PIECE_BYTES)
            assertTrue("$level", loadControl.loadsMore(loadedMs = 10_000))
            loadControl.load(PIECE_BYTES)
            assertFalse("$level", loadControl.loadsMore(loadedMs = 10_000))
        }
    }

    /** Media3 keeps a stream in the memory Android gives the app for its objects, where the app needs room for itself. */
    @Test
    fun whatIsKeptLeavesTheAppItsOwnMemory() {
        val graph = app.start()
        val expected = mapOf(
            RenderSetting.LIGHT to mapOf(96 to 16.0, 128 to 48.0, 192 to 64.0, 256 to 64.0, 512 to 64.0),
            RenderSetting.STANDARD to mapOf(96 to 16.0, 128 to 48.0, 192 to 112.0, 256 to 137.5, 512 to 137.5),
            RenderSetting.RICH to mapOf(96 to 16.0, 128 to 48.0, 192 to 112.0, 256 to 137.5, 512 to 137.5),
        )
        val kept = expected.mapValues { (level, byMemory) ->
            graph.drawAt(level)
            byMemory.mapValues { (allowed, _) -> graph.loadControl(allowed * MIB).run { open(); loadAll() } / MIB.toDouble() }
        }
        assertEquals("MiB kept, by the memory allowed", expected, kept)
    }

    /** The player is made once for the life of the screen, the level may change meanwhile. */
    @Test
    fun aLevelThatChangesCountsForTheNextStreamOfTheSamePlayer() {
        val graph = app.start()
        runBlocking { graph.database.await() }
        val loadControl = graph.loadControl()
        listOf(RenderSetting.STANDARD to true, RenderSetting.LIGHT to false, RenderSetting.RICH to true).forEach { (level, loadsMore) ->
            graph.drawAt(level)
            loadControl.open()
            loadControl.load(LIGHT_BYTES)
            assertEquals("$level", loadsMore, loadControl.loadsMore(loadedMs = 10_000))
        }
    }

    /** Nothing more being loaded, what it waits for would never come. */
    @Test
    fun aStreamTooHeavyForALightDevicePlaysOnWhatIsKept() {
        val graph = app.start()
        graph.drawAt(RenderSetting.LIGHT)
        val loadControl = graph.loadControl()

        loadControl.open()
        loadControl.load(LIGHT_BYTES - PIECE_BYTES)
        assertFalse(loadControl.plays(loadedMs = LIVE_START_MS - 1))
        assertFalse(loadControl.plays(loadedMs = 1_999, rebuffering = true))
        loadControl.load(PIECE_BYTES)
        assertTrue("it never starts", loadControl.plays(loadedMs = LIVE_START_MS - 1))
        assertTrue("it never starts again", loadControl.plays(loadedMs = 1_999, rebuffering = true))
    }

    @Test
    fun aLightDeviceStartsAChannelAsSoonAsTheOthers() {
        val graph = app.start()
        graph.drawAt(RenderSetting.LIGHT)
        val loadControl = graph.loadControl()

        loadControl.open()
        assertFalse(loadControl.plays(loadedMs = LIVE_START_MS - 1))
        assertTrue(loadControl.plays(loadedMs = LIVE_START_MS))
        assertFalse(loadControl.plays(loadedMs = 1_999, rebuffering = true))
        assertTrue(loadControl.plays(loadedMs = 2_000, rebuffering = true))
    }

    /** The player stops the stream before without waiting: a portal asked meanwhile would count it with the next. */
    @Test
    fun noAddressIsAskedWhileTheStreamBeforeIsStillOpen() {
        val graph = app.start()
        graph.who.answered()
        runBlocking { graph.database.await() }
        val before = graph.streamGate.ticket()
        graph.streamGate.enter(before)
        val asked = CountDownLatch(1)
        thread {
            runBlocking { graph.beforePlaying() }
            asked.countDown()
        }
        assertFalse("asked beside an open stream", asked.await(300, TimeUnit.MILLISECONDS))

        graph.streamGate.leave(before)
        assertTrue(asked.await(5, TimeUnit.SECONDS))
    }

    /** Started without any screen, with several profiles: the option is off, and nobody is waited for. */
    @Test
    fun nothingWaitsForWhoWatchesWhereItIsNotAsked() {
        val graph = app.start()
        runBlocking { checkNotNull(graph.createProfile("Léa", null, null).await()) }
        graph.start()
        runBlocking { withTimeout(10_000) { graph.beforePlaying() } }
        assertEquals(false, graph.who.isAsked.value)
    }

    /** What reads the option and the profiles fails: that is said elsewhere, and nobody is waited for either. */
    @Test
    fun nothingWaitsForWhoWatchesWhereTheDataDoesNotOpen() {
        val graph = app.start { throw SQLiteDiskIOException("fictive") }
        graph.start()
        runBlocking { withTimeout(10_000) { graph.beforePlaying() } }
        assertEquals(false, graph.who.isAsked.value)
    }

    /** The user chose [level], and the screens read it. */
    private fun AppGraph.drawAt(level: RenderSetting) = runBlocking {
        RenderLevelStore(DeviceSettingStore(database.await(), clock), Dispatchers.IO).saveSetting(level)
        assertEquals(level.forced, renderLevel())
    }

    /** What the app gives its player to load by. */
    private fun AppGraph.loadControl(maxMemory: Long = AMPLE_MEMORY): LoadControl = RealPacePlayers().use { players ->
        lateinit var given: LoadControl
        liveEngine(ApplicationProvider.getApplicationContext(), maxMemory = maxMemory) { context, _, loadControl ->
            players.create(context).also { given = loadControl }
        }.release()
        given
    }

    /** Loads the stream that is open for as long as more of it is asked for, never 50 s of it; how much that was, in bytes. */
    private fun LoadControl.loadAll(): Long {
        var kept = 0L
        while (loadsMore(loadedMs = 10_000)) {
            load(PIECE_BYTES)
            kept += PIECE_BYTES
        }
        return kept
    }

    /** Those the app gives its player. */
    private fun AppGraph.renderers(): LightRenderersFactory = RealPacePlayers().use { players ->
        lateinit var renderers: RenderersFactory
        liveEngine(ApplicationProvider.getApplicationContext()) { context, given, _ -> players.create(context).also { renderers = given } }.release()
        renderers as LightRenderersFactory
    }

    private fun AppGraph.withPlayer(check: (ExoPlayer) -> Unit) = RealPacePlayers().use { players ->
        lateinit var player: ExoPlayer
        val engine = liveEngine(ApplicationProvider.getApplicationContext()) { context, _, _ -> players.create(context).also { player = it } }
        check(player)
        engine.release()
    }
}

private const val MIB = 1024 * 1024L

/** What the app may take of a device that has plenty: not that of the machine the tests run on. */
private const val AMPLE_MEMORY = 512 * MIB

/** One of the pieces the player keeps a stream in. */
private const val PIECE_BYTES = 64 * 1024

/** What a light device keeps of a stream at most. */
private const val LIGHT_BYTES = 64 * 1024 * 1024

/** What the player itself keeps at most, for a picture (125 MiB) and a sound (12.5 MiB). */
private const val USUAL_BYTES = 2_200 * PIECE_BYTES
