package io.github.zimbrel.qorvel.tv

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.test.runner.AndroidJUnitRunner
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.tv.sync.TwoDevicesInstrumentedTest

/**
 * Runs the instrumented tests on [InstrumentedQorvelApplication]. Both live in the test APK alone: the
 * app that ships has nothing to switch its updates off with.
 */
class QorvelTestRunner : AndroidJUnitRunner() {
    override fun onCreate(arguments: Bundle) {
        leaveOutTwoDevices(arguments)
        super.onCreate(arguments)
    }

    /**
     * The tests that need two emulators are no part of the suite of one. Left out only when nobody asked for them, by a role or by their name: they are
     * then played, or fail, and `run-two-emulators.sh` never takes tests that were left out for tests that passed.
     */
    private fun leaveOutTwoDevices(arguments: Bundle) {
        val name = TwoDevicesInstrumentedTest::class.java.name
        if (arguments.containsKey("qorvelRole") || arguments.getString("class").orEmpty().contains(name)) return
        arguments.putString("notClass", listOfNotNull(arguments.getString("notClass"), name).joinToString(","))
    }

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
