package io.github.zimbrel.qorvel.desktop

import java.io.BufferedReader
import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class OnlyInstanceTest {
    private val folder: Path = Files.createTempDirectory("only-instance")
    private val socket = folder.resolve(OnlyInstance.CALLS).resolve(OnlyInstance.SOCKET)
    private val launches = mutableListOf<AnotherLaunch>()

    @AfterTest
    fun stop() {
        launches.forEach { it.kill() }
        folder.toFile().deleteRecursively()
    }

    private fun another(does: String = "answers", patience: Duration = 30.seconds) = AnotherLaunch(folder, does, patience).also { launches += it }

    private fun first() = assertIs<Launch.First>(OnlyInstance.take(folder, 10.seconds)).instance

    private fun files(): Set<String> = Files.walk(folder).use { all -> all.map { folder.relativize(it).toString() }.toList().toSet() }

    @Test
    fun aSecondLaunchHasTheFirstWindowShownAndOpensNothing() {
        first().use { instance ->
            val shown = AtomicInteger()
            instance.answer { shown.incrementAndGet(); true }.use {
                val before = files()
                repeat(2) { assertEquals("Shown", another().said()) }
                assertEquals(2, shown.get())
                assertEquals(before, files())
            }
        }
    }

    /** As when the thread of the windows is stuck. */
    @Test
    fun aFirstRunThatDoesNotAnswerLeavesTheSecondWithoutTheData() {
        val first = another("never answers")
        assertEquals("First", first.said())
        assertEquals(Launch.Unanswered, OnlyInstance.take(folder, 1.seconds))
        assertEquals(Launch.Unanswered, OnlyInstance.take(folder, 1.seconds), "nor the third, whatever the calls left waiting")
    }

    @Test
    fun aFirstRunStillStartingIsWaitedFor() {
        first().use { instance ->
            val second = another()
            Thread.sleep(1500)
            instance.answer { true }.use { assertEquals("Shown", second.said()) }
        }
    }

    /** Its window went between the call and the answer: the data are free as soon as the process is gone. */
    @Test
    fun aFirstRunThatClosesGivesItsPlaceToTheOneThatWaits() {
        val instance = first()
        val called = CountDownLatch(1)
        val answers = instance.answer { called.countDown(); false }
        val second = another()
        assertTrue(called.await(60, TimeUnit.SECONDS))
        answers.close()
        instance.close()
        assertEquals("First", second.said())
    }

    /** What it leaves on the disk stops nobody, the lock and the socket included. */
    @Test
    fun aRunThatWasKilledStopsNoLaunch() {
        val killed = another()
        assertEquals("First", killed.said())
        assertEquals("answering", killed.said())
        killed.kill()
        assertTrue(Files.exists(socket) && Files.exists(folder.resolve(OnlyInstance.LOCK_FILE)))
        first().use { instance -> instance.answer { true }.use { assertEquals("Shown", another().said()) } }
    }

    @Test
    fun launchesAtTheSameTimeMakeOneRun() {
        val said = List(4) { another() }.map { it.said() }
        assertEquals(listOf("First", "Shown", "Shown", "Shown"), said.map { it.toString() }.sorted())
    }

    @Test
    fun onlyTheUserOfTheAppCanCallItAndWhatIsSentToItIsNotRead() {
        first().use { instance ->
            val shown = AtomicInteger()
            // The first run answers and hangs up without reading: what is sent has to be there before, or there is nobody to send it to.
            val isSent = CountDownLatch(1)
            instance.answer { shown.incrementAndGet(); isSent.await(60, TimeUnit.SECONDS) }.use {
                assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(socket.parent)))
                assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(folder.resolve(OnlyInstance.LOCK_FILE))))
                SocketChannel.open(StandardProtocolFamily.UNIX).use { caller ->
                    caller.connect(UnixDomainSocketAddress.of(socket))
                    caller.write(ByteBuffer.wrap("open file:///etc/passwd\n".toByteArray()))
                    isSent.countDown()
                    val end = thread(isDaemon = true) { runCatching { while (caller.read(ByteBuffer.allocate(64)) >= 0) Unit } }
                    end.join(10_000)
                    assertTrue(!end.isAlive, "one byte at most, then the end")
                }
                assertEquals(1, shown.get())
                assertEquals("Shown", another().said(), "and the next is answered")
            }
        }
    }

    /** That of an app of before included, and all it holds with it: its lists have the addresses of the channels. */
    @Test
    fun nobodyElseReadsTheFolderOfTheData() {
        Files.createDirectories(folder.resolve("lists"))
        for (data in listOf(folder, folder.resolve("new/qorvel"))) {
            if (Files.exists(data)) Files.setPosixFilePermissions(data, PosixFilePermissions.fromString("rwxr-xr-x"))
            assertIs<Launch.First>(OnlyInstance.take(data, 1.seconds)).instance.close()
            assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(data)))
        }
    }

    /** A disk that has no such permissions refuses them, or knows nothing of them. */
    @Test
    fun aDiskWithoutPermissionsStopsNoLaunch() {
        for (refusal in listOf(IOException("not permitted"), UnsupportedOperationException())) {
            assertIs<Launch.First>(OnlyInstance.take(folder, 1.seconds) { _, _ -> throw refusal }).instance.close()
        }
    }

    @Test
    fun whereNoLockCanBeHadTheDataAreNotOpened() {
        val notAFolder = Files.writeString(folder.resolve("file"), "")
        assertEquals(Launch.Impossible, OnlyInstance.take(notAFolder.resolve("qorvel"), 1.seconds))
        Files.createDirectory(folder.resolve(OnlyInstance.LOCK_FILE))
        assertEquals(Launch.Impossible, OnlyInstance.take(folder, 1.seconds))
    }

    /** A socket has a short path: without one the first run opens all the same, and the second does not. */
    @Test
    fun aFolderWhosePathIsTooLongForASocketStillHasOneRun() {
        val deep = folder.resolve("d".repeat(120))
        val first = AnotherLaunch(deep, "answers", 10.seconds).also { launches += it }
        assertEquals("First", first.said())
        assertEquals("answering", first.said())
        assertEquals(Launch.Unanswered, OnlyInstance.take(deep, 500.milliseconds))
    }
}

/** Another launch of the app over [folder], in its own process: a lock is one process's against another's. */
internal class AnotherLaunch(folder: Path, does: String, patience: Duration) {
    private val process: Process = ProcessBuilder(
        Paths.get(System.getProperty("java.home"), "bin", "java").toString(), "-cp", System.getProperty("java.class.path"),
        AnotherLaunchProgram::class.java.name, folder.toString(), does, patience.inWholeMilliseconds.toString(),
    ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
    private val out: BufferedReader = process.inputStream.bufferedReader()

    /** The next thing it says, which is null once it is over. */
    fun said(): String? = CompletableFuture.supplyAsync { out.readLine() }.get(60, TimeUnit.SECONDS)

    fun kill() {
        process.destroyForcibly().waitFor(30, TimeUnit.SECONDS)
    }
}

/** Tells what its launch became, then stays until it is killed when it is the first. */
object AnotherLaunchProgram {
    @JvmStatic
    fun main(args: Array<String>) {
        val (folder, does, patience) = args
        val launch = OnlyInstance.take(Paths.get(folder), patience.toLong().milliseconds)
        println(if (launch is Launch.First) "First" else launch.toString())
        if (launch !is Launch.First) return
        if (does == "makes a key") {
            KeyringDeviceKey(launch.instance.folder, NoKeyring).create()
            println(KeyringDeviceKey.nameOf(Files.readAllBytes(launch.instance.folder.resolve(KeyringDeviceKey.KEY_FILE))))
        }
        launch.instance.answer { if (does == "never answers") Thread.sleep(Long.MAX_VALUE); true }
        println("answering")
        Thread.sleep(Long.MAX_VALUE)
    }
}
