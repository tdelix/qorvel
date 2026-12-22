package io.github.zimbrel.qorvel.mobile

import android.app.Application
import java.security.Security
import org.conscrypt.Conscrypt

open class MobileApplication : Application() {
    /** The app's dependencies; the only place they are assembled. */
    lateinit var graph: MobileGraph
        private set

    override fun onCreate() {
        super.onCreate()
        installTlsProvider()
        graph = MobileGraph(this)
    }

    /** TLS 1.3 and current cipher suites on Android 7, before any network call. */
    protected open fun installTlsProvider() {
        Security.insertProviderAt(Conscrypt.newProvider(), 1)
    }
}
