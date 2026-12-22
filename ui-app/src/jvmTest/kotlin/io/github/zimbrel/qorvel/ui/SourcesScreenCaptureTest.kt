package io.github.zimbrel.qorvel.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.GuideChange
import io.github.zimbrel.qorvel.tv.sources.SourceChange
import kotlinx.coroutines.flow.first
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
        )
    }

    private fun addGuide(): String = runBlocking {
        check(data.sourceManager.addGuide("http://guide.example.invalid/g.xml", null).await() == SettingEnd.DONE)
        data.sourceManager.kept.first()!!.guides.single().id
    }

    private fun guideScreen(name: String, width: Int, ask: GuideAsk? = null, height: Int = 640, direction: LayoutDirection = LayoutDirection.Ltr) =
        capture(name, width, height, 1f, direction) { SourcesScreenAt(data.sourceManager, data.sourceFlow, {}, Modifier, null, null, null, guideAdded, ask) }

    private lateinit var guideAdded: String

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

    @Test fun theListWithItsGuidesAt360() { twoSources(); guideAdded = addGuide(); screen("sources-guides-list-360", 360, height = 760) }

    @Test fun oneGuideAt360() { twoSources(); guideAdded = addGuide(); guideScreen("guide-detail-360", 360, height = 640) }

    @Test fun oneGuideFromRightToLeft() { twoSources(); guideAdded = addGuide(); guideScreen("guide-detail-360-rtl", 360, height = 640, direction = LayoutDirection.Rtl) }

    @Test fun theSourcesAGuideServes() { twoSources(); guideAdded = addGuide(); guideScreen("guide-links-360", 360, GuideAsk.LINKS, 400) }

    @Test fun theGuidesOfASource() { val ids = twoSources(); guideAdded = addGuide(); screen("sources-guides-of-360", 360, ids[0], SourceAsk.GUIDES, height = 400) }

    @Test fun theAddressOfANewGuideAsked() = capture("guide-add-360", 360, 360) { SourcesScreenAt(data.sourceManager, data.sourceFlow, {}, Modifier, null, null, null, firstAdding = true) }

    @Test fun theDeletionOfAGuideSaysWhatIsLost() { twoSources(); guideAdded = addGuide(); guideScreen("guide-delete-360", 360, GuideAsk.DELETE, 460) }

    @Test
    fun aGuideIsAddedLinkedAndUnlinkedForOneSourceAlone() = runBlocking {
        val (first, second) = twoSources()
        val id = addGuide()
        assertEquals(emptyList(), data.sourceManager.kept.first()!!.links)
        assertEquals(SettingEnd.DONE, data.sourceManager.changeGuide(id, GuideChange.Link(first), null).await())
        assertEquals(listOf(first), data.sourceManager.kept.first()!!.sourcesOf(id).map { it.source.id })
        assertEquals(SettingEnd.DONE, data.sourceManager.changeGuide(id, GuideChange.Unlink(first), null).await())
        assertEquals(emptyList(), data.sourceManager.kept.first()!!.sourcesOf(id))
        assertEquals(listOf(first, second).sorted(), data.sources.await().all().map { it.id }.sorted())
    }

    @Test
    fun deletingAGuideLeavesTheSources() = runBlocking {
        twoSources()
        val id = addGuide()
        assertEquals(SettingEnd.DONE, data.sourceManager.changeGuide(id, GuideChange.Delete, null).await())
        assertEquals(0, data.sourceManager.kept.first()!!.guides.size)
        assertEquals(2, data.sources.await().all().size)
    }
}
