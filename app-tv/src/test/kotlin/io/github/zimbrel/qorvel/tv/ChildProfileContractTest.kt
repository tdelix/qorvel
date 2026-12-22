package io.github.zimbrel.qorvel.tv

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** On the JVM, where nothing is drawn of the streams: what is asked of the provider tells. */
@Config(qualifiers = "fr-w960dp-h540dp")
@RunWith(RobolectricTestRunner::class)
class ChildProfileContractTest : ChildProfileContract() {
    override val context: Context get() = ApplicationProvider.getApplicationContext()
}
