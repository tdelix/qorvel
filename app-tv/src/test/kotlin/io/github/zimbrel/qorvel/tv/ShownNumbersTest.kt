package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** Whether the profile in use wants the numbers of the channels shown, from what it keeps to the lists the screens follow. Fictive values only. */
class ShownNumbersTest : ProfilesAppTest() {

    private suspend fun listsThatTell(shown: Boolean) = withTimeout(30.seconds) { graph.channelLists().filterNotNull().first { it.showsNumbers == shown } }

    @Test
    fun theListsTellItAsSoonAsItIsKeptAndEachChannelKeepsItsNumber() {
        graph = app.start()
        showPortal()
        runBlocking {
            assertFalse(graph.showsNumbers())
            val before = listsThatTell(shown = false).channels.mapValues { it.value.number }

            assertEquals(SettingEnd.DONE, graph.showNumbers(true).await())
            assertTrue(graph.showsNumbers())
            assertEquals(before, listsThatTell(shown = true).channels.mapValues { it.value.number })

            assertEquals(SettingEnd.DONE, graph.showNumbers(false).await())
            assertFalse(graph.showsNumbers())
            listsThatTell(shown = false)
        }
    }
}
