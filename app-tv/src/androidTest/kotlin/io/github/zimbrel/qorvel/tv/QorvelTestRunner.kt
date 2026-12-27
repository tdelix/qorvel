package io.github.zimbrel.qorvel.tv

import android.app.Activity
import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner
import io.github.zimbrel.qorvel.core.device.AppInterface

/**
 * Runs the instrumented tests on [InstrumentedQorvelApplication]. Both live in the test APK alone: the
 * app that ships has nothing to switch its updates off with.
 */
class QorvelTestRunner : AndroidJUnitRunner() {
    override fun newApplication(loader: ClassLoader, className: String, context: Context): Application =
        super.newApplication(loader, InstrumentedQorvelApplication::class.java.name, context)
}

/** The app as shipped, but for its releases, never read from GitHub: nothing answers on this port. On the TV: the emulator is a phone. */
class InstrumentedQorvelApplication : QorvelApplication() {
    override val toldInterface: AppInterface = AppInterface.TV

    /** Told once the app is ready to be opened anew, in the place of the process that would end this one, and the tests with it. */
    @Volatile
    var onReopen: (() -> Unit)? = null

    override fun reopen(from: Activity) = checkNotNull(onReopen) { "no test wants the app opened anew" }()

    override val updateApiUrl: String = "http://127.0.0.1:1"
}
