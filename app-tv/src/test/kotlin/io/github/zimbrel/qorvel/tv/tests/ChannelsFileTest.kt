package io.github.zimbrel.qorvel.tv.tests

import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChannelsFileTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val file get() = File(folder.root, ChannelsFile.NAME)

    private val channels = ChannelsFile("app.example") { folder.root }

    @Test
    fun whatIsWrittenIsThereWholeAndAloneInTheFolder() = runBlocking {
        channels.write { it.append("first\n"); 1 }

        assertEquals(2, channels.write { it.append("a\nb\n"); 2 })

        assertEquals("a\nb\n", file.readText())
        assertEquals(listOf(ChannelsFile.NAME), folder.root.list()?.toList())
    }

    @Test
    fun aWriteThatFailsLeavesTheFormerFileWhole() = runBlocking {
        channels.write { it.append("former\n"); 1 }

        assertThrows(IOException::class.java) { runBlocking { channels.write { it.append("cut"); throw IOException("cut short") } } }

        assertEquals("former\n", file.readText())
        assertEquals(listOf(ChannelsFile.NAME), folder.root.list()?.toList())
    }

    @Test
    fun withoutASharedStorageNothingIsWritten() {
        val nowhere = ChannelsFile("app.example") { null }
        assertThrows(IOException::class.java) { runBlocking { nowhere.write { it.append("a"); 1 } } }
    }

    @Test
    fun itsPlaceIsThatAComputerShows() {
        assertEquals("Android/data/app.example/files/qorvel-channels.csv", channels.shownPath)
    }
}
