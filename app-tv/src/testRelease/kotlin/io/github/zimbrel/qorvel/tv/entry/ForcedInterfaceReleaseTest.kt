package io.github.zimbrel.qorvel.tv.entry

import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.tv.QorvelApplication
import java.io.File
import java.net.URI
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The build that is published knows nothing of the interface the emulators are told to open. */
@RunWith(RobolectricTestRunner::class)
@Config(application = ForcedInterfaceReleaseTest.Told::class)
class ForcedInterfaceReleaseTest {
    class Told : TvQorvelApplication() {
        override fun onCreate() {
            Settings.Global.putString(contentResolver, KEY, "touch")
            super.onCreate()
        }
    }

    @Test
    fun theReleaseOpensItsOwnWhateverItIsTold() {
        val app = ApplicationProvider.getApplicationContext<QorvelApplication>()
        assertEquals(AppInterface.TV, app.opened)
        assertTrue(runCatching { app.graph }.isSuccess)
    }

    /** None of its classes has the name of the setting. */
    @Test
    fun theReleaseDoesNotHaveItsName() {
        val own = QorvelApplication::class.java.name.replace('.', '/') + ".class"
        val place = checkNotNull(QorvelApplication::class.java.classLoader?.getResource(own)).toString()
        val classes = if (place.startsWith("jar:")) {
            ZipFile(File(URI(place.removePrefix("jar:").substringBefore("!/")))).use { jar ->
                jar.entries().asSequence().filter { it.name.endsWith(".class") }.map { it.name to jar.getInputStream(it).readBytes() }.toList()
            }
        } else {
            File(URI(place.removeSuffix(own))).walk().filter { it.extension == "class" }.map { it.name to it.readBytes() }.toList()
        }
        assertTrue("the classes of the app are read, ${classes.size} of them", classes.size > 500)
        assertEquals(emptyList<String>(), classes.filter { (_, bytes) -> KEY in String(bytes, Charsets.ISO_8859_1) }.map { it.first })
    }

    private companion object {
        const val KEY = "qorvel_interface"
    }
}
