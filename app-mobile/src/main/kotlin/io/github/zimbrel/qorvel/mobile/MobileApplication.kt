package io.github.zimbrel.qorvel.mobile

import android.app.Application
import java.security.Security
import org.conscrypt.Conscrypt

open class MobileApplication : Application() {
    /** The app's dependencies; the only place they are assembled, made when the first screen asks for them. */
    open val graph: MobileGraph by lazy { MobileGraph(this) }

    override fun onCreate() {
        super.onCreate()
        installTlsProvider()
    }

    /** TLS 1.3 and current cipher suites on Android 7, before any network call. */
    protected open fun installTlsProvider() {
        Security.insertProviderAt(Conscrypt.newProvider(), 1)
    }
}
