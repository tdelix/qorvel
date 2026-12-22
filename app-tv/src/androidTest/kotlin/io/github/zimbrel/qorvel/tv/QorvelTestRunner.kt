package io.github.zimbrel.qorvel.tv

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner

/**
 * Runs the instrumented tests on [InstrumentedQorvelApplication]. Both live in the test APK alone: the
 * app that ships has nothing to switch its updates off with.
 */
class QorvelTestRunner : AndroidJUnitRunner() {
    override fun newApplication(loader: ClassLoader, className: String, context: Context): Application =
        super.newApplication(loader, InstrumentedQorvelApplication::class.java.name, context)
}

/** The app as shipped, but for its releases, never read from GitHub: nothing answers on this port. */
class InstrumentedQorvelApplication : QorvelApplication() {
    override val updateApiUrl: String = "http://127.0.0.1:1"
}
