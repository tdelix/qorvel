package io.github.zimbrel.qorvel.tv.guide

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import io.github.zimbrel.qorvel.core.db.GuideRows
import io.github.zimbrel.qorvel.core.db.GuideWindow
import java.util.Collections
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the guide shows is read on another thread than that of the screen, which alone reads the states of the screen. */
class GuideReadingTest {
    private var hour by mutableIntStateOf(0)

    private fun window() = Instant.fromEpochSeconds(0).let { GuideWindow(emptyList(), it + hour.hours, it + (hour + 3).hours) }

    @Test
    fun theStatesOfTheScreenAreReadOnItsThreadAlone() = runBlocking {
        val threads = Collections.synchronizedSet(mutableSetOf<Thread>())
        val read = mutableListOf<GuideWindow>()
        val reading = launch {
            readShown(
                wanted = { threads += Thread.currentThread(); window() },
                read = { shown -> shown.map { GuideRows(it, emptyList()) }.flowOn(Dispatchers.IO) },
                onRead = { read += it.window },
            )
        }
        suspend fun awaitRead() = withTimeout(10_000) { while (read.lastOrNull() != window()) delay(5) }
        awaitRead()
        hour = 1
        Snapshot.sendApplyNotifications()
        awaitRead()
        reading.cancel()
        assertEquals(setOf(Thread.currentThread()), threads.toSet())
    }
}
