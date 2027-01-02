package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.classify.ChannelDatabase
import io.github.zimbrel.qorvel.core.classify.Csv
import io.github.zimbrel.qorvel.core.classify.QorvelChannelList
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The copy of the iptv-org database is read once, off the main thread, and never from the network. */
class ChannelDatabaseLoadTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val io = Executors.newSingleThreadExecutor { Thread(it, IO_THREAD) }
    private val ioDispatcher = io.asCoroutineDispatcher()

    @AfterTest
    fun close() {
        ioDispatcher.close()
        driver.close()
    }

    @Test
    fun theClassifierReadsItAtItsFirstRunOnItsInputOutputContext() = runBlocking {
        val threads = mutableListOf<String>()
        val classifier = ChannelClassifier(database, DeviceSettingStore(database, FixedClock(FIXED_INSTANT)), ioDispatcher, channelDatabase = {
            // Without the name of the coroutine the debug mode of the tests adds.
            threads += Thread.currentThread().name.substringBefore(" @")
            ChannelDatabase.empty()
        })
        assertEquals(emptyList(), threads, "not read by the constructor")

        classifier.classifyDue()
        classifier.classifyDue()
        assertEquals(listOf(IO_THREAD), threads)
    }

    @Test
    fun noNetworkClientIsReachedFromTheReader() {
        val reader = listOf(ChannelDatabase::class.java, ChannelDatabase.Companion::class.java, Csv::class.java, QorvelChannelList::class.java) +
            Class.forName("io.github.zimbrel.qorvel.core.classify.BundledChannelDatabase_jvmAndAndroidKt")
        reader.forEach { type ->
            val bytes = type.getResourceAsStream("/${type.name.replace('.', '/')}.class")!!.use { it.readBytes() }.decodeToString(throwOnInvalidSequence = false)
            NETWORK.forEach { assertTrue(it !in bytes, "${type.simpleName} refers to $it") }
        }
    }

    private companion object {
        const val IO_THREAD = "test-io"
        val NETWORK = listOf("io/ktor", "okhttp3", "java/net/", "NetClient")
    }
}
