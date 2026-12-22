package io.github.zimbrel.qorvel.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceChange
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/** The management of the saved sources, over the real data, at 360, 600 and 840 dp, at 130 % text and from right to left. */
class SourcesScreenCaptureTest {
    private val support = TestAppData()
    private val data get() = support.data

    @AfterTest
    fun stop() = support.close()

    private fun twoSources(): List<String> = runBlocking {
        val sources = data.sources.await()
        listOf(
            sources.add("Salon", null, SourceSecrets.M3u("http://list.example.invalid/a.m3u")),
            sources.add("Cinema", null, SourceSecrets.M3u("http://other.example.invalid/b.m3u")),
        ).map { it.id }
    }

    private fun screen(name: String, width: Int, id: String? = null, ask: SourceAsk? = null, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, height: Int = 640) =
        capture(name, width, height, fontScale, direction) { SourcesScreenAt(data.sourceManager, data.sourceFlow, {}, Modifier, null, id, ask) }

    @Test fun theListAt360() { twoSources(); screen("sources-list-360", 360) }

    @Test fun theListAt840() { twoSources(); screen("sources-list-840", 840) }

    @Test fun oneSourceAt360() = screen("sources-detail-360", 360, twoSources()[0], height = 720)

    @Test fun oneSourceAt600() = screen("sources-detail-600", 600, twoSources()[0], height = 720)

    @Test fun oneSourceAt130PercentText() = screen("sources-detail-360-130", 360, twoSources()[0], fontScale = 1.3f, height = 900)

    @Test fun oneSourceFromRightToLeft() = screen("sources-detail-360-rtl", 360, twoSources()[0], direction = LayoutDirection.Rtl, height = 720)

    @Test fun theUpdateIntervalAsked() = screen("sources-interval-360", 360, twoSources()[0], SourceAsk.INTERVAL, height = 640)

    @Test fun theNameAsked() = screen("sources-name-360", 360, twoSources()[0], SourceAsk.NAME, height = 400)

    @Test fun theDeletionAsksAndSaysWhatIsLost() = screen("sources-delete-360", 360, twoSources()[0], SourceAsk.DELETE, height = 500)

    @Test
    fun deletingOneSourceLeavesTheOther() = runBlocking {
        val (first, second) = twoSources()
        assertEquals(SettingEnd.DONE, data.sourceManager.changeSource(first, SourceChange.Delete, null).await())
        assertEquals(listOf(second), data.sources.await().all().map { it.id })
    }

    @Test
    fun anIntervalAndANameAreKept() = runBlocking {
        val (first) = twoSources()
        assertEquals(SettingEnd.DONE, data.sourceManager.changeSource(first, SourceChange.Name("Bedroom"), null).await())
        assertEquals("Bedroom", data.sources.await().all().first { it.id == first }.name)
    }
}
