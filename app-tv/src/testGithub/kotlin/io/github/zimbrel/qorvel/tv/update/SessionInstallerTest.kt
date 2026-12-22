package io.github.zimbrel.qorvel.tv.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.tv.QorvelApplication
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/** The installation session and its statuses; installing for real is tried on a device. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [RecordingPackageInstaller::class, RecordingSession::class])
class SessionInstallerTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val apk = ByteArray(200_000) { (it * 31 % 251).toByte() }
    private val confirmations = mutableListOf<Intent>()
    private lateinit var installer: SessionInstaller

    @Before
    fun setUp() = RecordingSessions.reset()

    private fun apkFile(): File = temp.newFile("qorvel-20.apk").apply { writeBytes(apk) }

    private fun TestScope.installing(file: File = apkFile()): Deferred<InstallOutcome> {
        installer = SessionInstaller(context, StandardTestDispatcher(testScheduler))
        return async { installer.install(file) { confirmations += it } }.also { runCurrent() }
    }

    private fun status(code: Int, session: Int = RecordingSessions.last, confirmation: Intent? = null): Intent = Intent()
        .putExtra(PackageInstaller.EXTRA_SESSION_ID, session)
        .putExtra(PackageInstaller.EXTRA_STATUS, code)
        .putExtra(Intent.EXTRA_INTENT, confirmation)

    @Test
    fun theWholeApkIsCommittedForThisApp() = runTest {
        val outcome = installing()

        val session = RecordingSessions.sessions.getValue(RecordingSessions.last)
        assertEquals(PackageInstaller.SessionParams.MODE_FULL_INSTALL, session.mode)
        assertEquals(context.packageName, session.packageName)
        assertEquals(apk.size.toLong(), session.announcedSize)
        assertArrayEquals(apk, session.bytes.toByteArray())
        assertNotNull(session.receiver)
        assertTrue(session.closed)
        assertFalse("waits for the system", outcome.isCompleted)

        installer.onStatus(status(PackageInstaller.STATUS_SUCCESS))
        assertEquals(InstallOutcome.INSTALLED, outcome.await())
    }

    @Test
    fun theConfirmationOfTheSystemIsHandedOverWithoutEndingTheSession() = runTest {
        val outcome = installing()
        installer.onStatus(status(PackageInstaller.STATUS_PENDING_USER_ACTION, confirmation = Intent("confirm")))
        runCurrent()

        assertEquals(listOf("confirm"), confirmations.map { it.action })
        assertFalse(outcome.isCompleted)

        installer.onStatus(status(PackageInstaller.STATUS_SUCCESS))
        assertEquals(InstallOutcome.INSTALLED, outcome.await())
    }

    @Test
    fun eachEndHasItsOutcome() = runTest {
        val ends = mapOf(
            PackageInstaller.STATUS_FAILURE_ABORTED to InstallOutcome.CANCELLED,
            PackageInstaller.STATUS_FAILURE_STORAGE to InstallOutcome.NO_SPACE,
            PackageInstaller.STATUS_FAILURE to InstallOutcome.FAILED,
            PackageInstaller.STATUS_FAILURE_CONFLICT to InstallOutcome.FAILED,
        )
        val file = apkFile()
        ends.forEach { (code, expected) ->
            val outcome = installing(file)
            installer.onStatus(status(code))
            assertEquals(expected, outcome.await())
        }
    }

    @Test
    fun aConfirmationWithoutScreenIsAFailureAndDropsTheSession() = runTest {
        val outcome = installing()
        installer.onStatus(status(PackageInstaller.STATUS_PENDING_USER_ACTION))

        assertEquals(InstallOutcome.FAILED, outcome.await())
        assertTrue(RecordingSessions.sessions.getValue(1).abandoned)
    }

    @Test
    fun aFileClearedFromTheCacheOpensNoSession() = runTest {
        assertEquals(InstallOutcome.FILE_MISSING, installing(File(temp.root, "gone.apk")).await())
        assertTrue(RecordingSessions.sessions.isEmpty())
    }

    @Test
    fun aFullDeviceIsSaidAndDropsTheSession() = runTest {
        RecordingSessions.failWrite = IOException("no space left")
        assertEquals(InstallOutcome.NO_SPACE, installing().await())
        assertTrue(RecordingSessions.sessions.getValue(1).abandoned)
    }

    @Test
    fun aRefusedCommitIsAFailureAndDropsTheSession() = runTest {
        RecordingSessions.failCommit = SecurityException("refused")
        assertEquals(InstallOutcome.FAILED, installing().await())
        assertTrue(RecordingSessions.sessions.getValue(1).abandoned)
    }

    @Test
    fun aRefusedSessionIsAFailure() = runTest {
        RecordingSessions.failCreation = IllegalStateException("Too many active sessions")
        assertEquals(InstallOutcome.FAILED, installing().await())
    }

    @Test
    fun givingUpDropsTheSession() = runTest {
        val outcome = installing()
        outcome.cancelAndJoin()
        assertTrue(RecordingSessions.sessions.getValue(1).abandoned)
    }

    @Test
    fun theStatusOfAnotherSessionIsIgnored() = runTest {
        val outcome = installing()
        installer.onStatus(status(PackageInstaller.STATUS_SUCCESS, session = 99))
        runCurrent()
        assertFalse(outcome.isCompleted)
        outcome.cancelAndJoin()
    }

    @Test
    fun theSessionsOfAKilledProcessAreDropped() = runTest {
        installing().cancelAndJoin()
        RecordingSessions.sessions.getValue(1).abandoned = false

        installer.abandonStale()

        assertTrue(RecordingSessions.sessions.getValue(1).abandoned)
    }

    /** The sender given to the system reaches the manifest's receiver, then the installer of the graph. */
    @Test
    fun theStatusSenderReachesTheInstallerOfTheApp() = runBlocking {
        val ofTheApp = ((context as QorvelApplication).graph.selfUpdate as GitHubSelfUpdate).installer
        val outcome = async(Dispatchers.IO) { ofTheApp.install(apkFile()) {} }
        withTimeout(10_000) { while (RecordingSessions.sessions.values.lastOrNull()?.receiver == null) delay(10) }

        val sender = checkNotNull(RecordingSessions.sessions.getValue(1).receiver)
        // As the system does: the extras are added to the intent of the sender.
        sender.sendIntent(context, 0, status(PackageInstaller.STATUS_SUCCESS), null, null)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(InstallOutcome.INSTALLED, outcome.await())
    }
}
