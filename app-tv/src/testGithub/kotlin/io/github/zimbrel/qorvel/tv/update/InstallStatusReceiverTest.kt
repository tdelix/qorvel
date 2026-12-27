package io.github.zimbrel.qorvel.tv.update

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.tv.entry.TouchQorvelApplication
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The system tells how an installation goes whatever the interface that is opened meanwhile. */
@RunWith(RobolectricTestRunner::class)
class InstallStatusReceiverTest {
    @Test
    @Config(application = TouchQorvelApplication::class)
    fun aStatusThatComesInTheInterfaceOfAFingerIsLeftAlone() {
        InstallStatusReceiver().onReceive(ApplicationProvider.getApplicationContext<Context>(), Intent())
    }
}
