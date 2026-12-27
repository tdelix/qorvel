package io.github.zimbrel.qorvel.tv.sources

import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.player.KeptName
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.PASSWORD
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.USER
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** When what opens a film is deleted: with what it was kept for. Fictive values only. */
@RunWith(RobolectricTestRunner::class)
class KeptOpeningsAppTest {
    @get:Rule
    val app = SourceTestApp()

    private val graph by lazy { app.start() }

    private suspend fun source(): String {
        app.serveXtream()
        return SourceEntry.Xtream(app.address("/panel"), USER, PASSWORD).resolve().let { graph.sources.await().add("Panel", it.addresses.single(), it.secrets) }
    }

    private fun kept(vararg of: KeptName) = of.toList().onEach { name -> graph.keptOpenings.fileOf(name).also { it.parentFile?.mkdirs() }.writeText("kept") }

    private fun List<KeptName>.left() = filter { graph.keptOpenings.fileOf(it).exists() }

    @Test
    fun aMovieSeenOrTakenOutOfThoseToResumeIsForgotten() = runBlocking<Unit> {
        val source = source()
        val all = kept(graph.movieKept(source, "1"), graph.movieKept(source, "2"), graph.movieKept(source, "3"), graph.episodeKept(source, "1", "1"))
        graph.keepMovieResume("someone", source, "1", 1_500_000, 2_400_000)
        assertEquals("kept as long as it is to be resumed", all, all.left())
        graph.keepMovieSeen("someone", source, "1")
        assertEquals(all.drop(1), all.left())
        graph.leaveBegunMovie("someone", source, "2")
        assertEquals(all.drop(2), all.left())
    }

    @Test
    fun anEpisodeSeenIsForgottenAndAllThoseOfASeriesTakenOut() = runBlocking<Unit> {
        val source = source()
        val all = kept(graph.episodeKept(source, "7", "1"), graph.episodeKept(source, "7", "2"), graph.episodeKept(source, "7", "3"), graph.episodeKept(source, "8", "1"), graph.movieKept(source, "7"))
        graph.keepEpisodeSeen("someone", source, "7", "1")
        assertEquals(all.drop(1), all.left())
        graph.leaveBegunSeries("someone", source, "7")
        assertEquals(all.drop(3), all.left())
    }

    @Test
    fun aSourceDeletedTakesTheOpeningsOfItsFilmsWithIt() = runBlocking<Unit> {
        val source = source()
        val all = kept(graph.movieKept(source, "1"), graph.episodeKept(source, "7", "1"), graph.movieKept("another", "1"))
        assertEquals(SettingEnd.DONE, graph.sourceManager.changeSource(source, SourceChange.Delete, pass = null).await())
        withTimeout(TIMEOUT_MS) { while (all.left().size > 1) delay(10) }
        assertEquals(all.takeLast(1), all.left())
    }
}
