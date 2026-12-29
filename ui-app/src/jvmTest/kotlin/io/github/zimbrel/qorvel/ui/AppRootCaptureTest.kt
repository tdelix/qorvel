package io.github.zimbrel.qorvel.ui

import androidx.compose.ui.Modifier
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** The window of the app: the first opening, then the sources, at the widths of a phone, a tablet and a desktop window. */
class AppRootCaptureTest {
    private val support = TestAppData()
    private val data get() = support.data

    @AfterTest
    fun stop() = support.close()

    private fun saved() = runBlocking {
        data.sources.await().add("Salon", null, SourceSecrets.M3u("http://list.example.invalid/a.m3u"))
        data.sourceManager.kept.first { it?.sources?.size == 1 }
    }

    private fun window(name: String, width: Int, height: Int = 640, page: AppPage = AppPage.HOME) {
        // The first read of the sources comes a moment after the window: the screen is drawn once it has.
        runBlocking { data.sourceManager.kept.first(); delay(200) }
        capture(name, width, height) { AppRootAt(data, Modifier, page) }
    }

    @Test fun firstOpeningAt360() = window("app-first-360", 360)

    @Test fun firstSourcesAt360() = window("app-first-sources-360", 360, page = AppPage.SOURCES)

    @Test fun firstOpeningAt840() = window("app-first-840", 840, 520)

    @Test fun sourcesAt360() { saved(); window("app-sources-360", 360, page = AppPage.SOURCES) }

    @Test fun sourcesAt600() { saved(); window("app-sources-600", 600, page = AppPage.SOURCES) }

    @Test fun sourcesAt840() { saved(); window("app-sources-840", 840, 520) }
}
