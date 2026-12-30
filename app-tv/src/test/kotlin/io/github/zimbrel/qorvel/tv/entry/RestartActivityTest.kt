package io.github.zimbrel.qorvel.tv.entry

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.tv.MainActivity
import io.github.zimbrel.qorvel.tv.QorvelApplication
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowProcess

/** The process that opens the app anew: it ends the former one, and nothing starts before that one is gone. */
@RunWith(RobolectricTestRunner::class)
class RestartActivityTest {
    /** The application as that process has it. */
    class InTheRestart : PlainQorvelApplication() {
        override val nameOfProcess: String get() = "$packageName:restart"
    }

    private val app: QorvelApplication = ApplicationProvider.getApplicationContext()

    /** The entry asked for, null for none, and whether the activity is over. */
    private fun restartAfter(former: Int): Pair<Intent?, Boolean> {
        val activity = Robolectric.buildActivity(RestartActivity::class.java, RestartActivity.after(former, app)).create().get()
        return shadowOf(app).nextStartedActivity to activity.isFinishing
    }

    @Test
    @Config(application = InTheRestart::class)
    fun theAppIsOpenedByItsEntryOnceTheFormerProcessIsGone() {
        val (entry, isOver) = restartAfter(NOBODY)
        assertTrue("the former one is ended", ShadowProcess.wasKilled(NOBODY))
        assertEquals(MainActivity::class.java.name, entry?.component?.className)
        val anew = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        assertEquals("no screen of before is left under it", anew, checkNotNull(entry).flags and anew)
        assertEquals("as the icon opens it", setOf(Intent.CATEGORY_LAUNCHER), entry.categories)
        assertNull("which names no package: another intent would open a second screen", entry.`package`)
        assertTrue(isOver)
        assertTrue("nor does this process stay", ShadowProcess.wasKilled(Process.myPid()))
    }

    /** The launcher of a TV asks for another one of its categories: another intent would open a second screen over the first at the next press. */
    @Test
    @Config(application = InTheRestart::class)
    fun onATvItIsOpenedAsItsLauncherDoes() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        assertEquals(setOf(Intent.CATEGORY_LEANBACK_LAUNCHER), restartAfter(NOBODY).first?.categories)
    }

    /** The end of this process is only noted down by the tests: it stays there. */
    @Test
    @Config(application = InTheRestart::class)
    fun nothingIsOpenedBesideAProcessThatDoesNotEnd() {
        val from = SystemClock.elapsedRealtime()
        val stays = ProcessHandle.current().pid().toInt()
        val (entry, isOver) = restartAfter(stays)
        assertTrue(ShadowProcess.wasKilled(stays))
        assertNull("two processes would be two streams", entry)
        assertTrue("it does not wait for ever", isOver && SystemClock.elapsedRealtime() - from in 1_000..9_000)
    }

    @Test
    @Config(application = InTheRestart::class)
    fun thatProcessHasNoGraphAndTakesNoStartOfTheApp() {
        assertNull(app.tvGraph)
        assertNull(app.mobileGraph)
        assertFalse("a trial would be begun by it", File(app.dataDir, "shared_prefs/interface.xml").exists())
        assertFalse(app.getDatabasePath("qorvel.db").exists())
    }

    @Test
    @Config(application = TvQorvelApplication::class)
    fun theScreenOfTheTvAsksForItOnlyOnceItsStreamIsClosed() {
        val gate = app.graph.streamGate
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val ticket = gate.ticket()
        gate.enter(ticket)

        controller.get().restart()
        controller.get().restart()
        assertFalse("nothing is asked of a provider any more", app.graph.inFront.value)
        ShadowLooper.idleMainLooper(3, TimeUnit.SECONDS)
        assertNull("the stream is open", shadowOf(app).nextStartedActivity)

        gate.leave(ticket)
        val asked = comes { shadowOf(app).nextStartedActivity }
        assertEquals(RestartActivity::class.java.name, asked?.component?.className)
        assertNull("once", comes(tries = 20) { shadowOf(app).nextStartedActivity })
    }

    /** What is written is so on another thread. */
    private fun comes(tries: Int = 500, read: () -> Intent?): Intent? {
        repeat(tries) {
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            read()?.let { return it }
            Thread.sleep(10)
        }
        return null
    }

    private companion object {
        /** Above any the system gives. */
        const val NOBODY = 2_000_000_000
    }
}
