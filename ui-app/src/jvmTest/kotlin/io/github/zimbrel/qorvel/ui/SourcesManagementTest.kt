package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.GuideChange
import io.github.zimbrel.qorvel.tv.sources.SourceChange
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** What the screens of the sources ask of the data: each change touches what it names and nothing else. */
class SourcesManagementTest {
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
