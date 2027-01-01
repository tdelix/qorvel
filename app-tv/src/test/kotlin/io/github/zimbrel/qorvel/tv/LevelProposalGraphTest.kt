package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.device.JankPolicy
import io.github.zimbrel.qorvel.core.device.LevelProposal
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderLevelStore
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import io.github.zimbrel.qorvel.tv.work.TestClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Instant

/** The proposal of a lighter level, from the frames to the level kept; nothing changes before the answer. */
@RunWith(RobolectricTestRunner::class)
class LevelProposalGraphTest {

    @get:Rule
    val app = SourceTestApp()

    private val now = Instant.fromEpochSeconds(1_800_000_000)

    @Before
    fun fixTheClock() {
        app.clock = TestClock(now)
    }

    private suspend fun AppGraph.store() = RenderLevelStore(DeviceSettingStore(database.await(), app.clock), Dispatchers.IO)

    private fun AppGraph.stutter() {
        var at = 0L
        repeat(JankPolicy.JANKY_WINDOWS_TO_PROPOSE + 1) {
            repeat(300) { levelProposals.onFrame(it < 100, at + it * 90L) }
            at += JankPolicy.WINDOW_MILLIS
        }
    }

    private suspend fun AppGraph.measured(level: RenderLevel): AppGraph {
        store().saveMeasuredLevel(level)
        start()
        CoroutineScope(Dispatchers.IO).launch { followLevelProposals() }
        withTimeout(TIMEOUT_MS) { while (renderLevelInUse.first() != level || !levelProposals.isWanted()) delay(20) }
        return this
    }

    @Test
    fun aProposalChangesNothingUntilItIsAcceptedThenTheLevelGoesDownAndStaysAutomatic() = runBlocking {
        val graph = app.start().measured(RenderLevel.RICH)
        graph.stutter()

        assertEquals(LevelProposal(RenderLevel.RICH, RenderLevel.STANDARD), graph.levelProposals.proposal.first())
        assertEquals(RenderLevel.RICH, graph.renderLevelInUse.first())

        graph.acceptLevelProposal()

        withTimeout(TIMEOUT_MS) { while (graph.renderLevelInUse.first() != RenderLevel.STANDARD) delay(20) }
        assertEquals(RenderSetting.AUTOMATIC, graph.store().loadSetting())
        assertNull(graph.levelProposals.proposal.first())
    }

    @Test
    fun aRefusalIsKeptAWeekAndAFreshLaunchStillRespectsIt() = runBlocking {
        val graph = app.start().measured(RenderLevel.STANDARD)
        graph.stutter()

        graph.refuseLevelProposal()

        withTimeout(TIMEOUT_MS) { while (graph.store().loadProposalSleep() == null) delay(20) }
        assertEquals(now + JankPolicy.SLEEP_AFTER_REFUSAL, graph.store().loadProposalSleep())
        assertEquals(RenderLevel.STANDARD, graph.renderLevelInUse.first())

        val relaunched = app.start()
        relaunched.start()
        CoroutineScope(Dispatchers.IO).launch { relaunched.followLevelProposals() }
        withTimeout(TIMEOUT_MS) { while (relaunched.levelProposals.sleepsUntil() == null) delay(20) }
        assertEquals(now + JankPolicy.SLEEP_AFTER_REFUSAL, relaunched.levelProposals.sleepsUntil())
        assertFalse(relaunched.levelProposals.isWanted())
        relaunched.stutter()
        assertNull(relaunched.levelProposals.proposal.first())
    }
}
