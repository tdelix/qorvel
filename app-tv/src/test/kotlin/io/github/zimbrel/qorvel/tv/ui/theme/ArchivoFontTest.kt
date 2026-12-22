package io.github.zimbrel.qorvel.tv.ui.theme

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import io.github.zimbrel.qorvel.resources.Res
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.ByteBuffer

/**
 * Archivo ships as static TTFs (Android 7 ignores variable fonts and falls back to Roboto without a
 * word), Latin and Latin Extended, with its OFL licence. Read from the packaged assets.
 */
@RunWith(RobolectricTestRunner::class)
class ArchivoFontTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun font(name: String): Ttf =
        Ttf(context.assets.open("$ASSETS/font/$name.ttf").use { it.readBytes() })

    @Test
    fun threeStaticWeights() {
        mapOf("archivo_regular" to 400, "archivo_bold" to 700, "archivo_extrabold" to 800).forEach { (name, weight) ->
            val ttf = font(name)
            assertFalse("$name is a variable font", ttf.has("fvar"))
            assertEquals(name, weight, ttf.weightClass())
        }
    }

    @Test
    fun coversLatinAndLatinExtended() {
        listOf("archivo_regular", "archivo_bold", "archivo_extrabold").forEach { name ->
            val ttf = font(name)
            "Aéçøßłőșž€0123456789".forEach { char -> assertTrue("$name lacks $char", ttf.maps(char.code)) }
        }
    }

    @Test
    fun keepsTabularFigures() {
        assertTrue(font("archivo_regular").hasFeature("tnum"))
    }

    @Test
    fun licenceIsPackaged() = runTest {
        val licence = Res.readBytes("files/archivo-ofl.txt").decodeToString()
        assertTrue(licence.contains("SIL Open Font License, Version 1.1"))
        assertTrue(licence.contains("Archivo"))
    }

    /** The few tables of a TrueType file the test needs. */
    private class Ttf(bytes: ByteArray) {
        private val buffer = ByteBuffer.wrap(bytes)
        private val tables: Map<String, Int> = (0 until u16(4)).associate { index ->
            val record = 12 + index * 16
            String(bytes, record, 4, Charsets.US_ASCII) to buffer.getInt(record + 8)
        }

        private fun u16(at: Int) = buffer.getShort(at).toInt() and 0xFFFF

        fun has(tag: String) = tag in tables

        fun weightClass() = u16(tables.getValue("OS/2") + 4)

        fun maps(codePoint: Int): Boolean {
            val cmap = tables.getValue("cmap")
            return (0 until u16(cmap + 2)).any { index ->
                val subtable = cmap + buffer.getInt(cmap + 4 + index * 8 + 4)
                when (u16(subtable)) {
                    4 -> format4(subtable, codePoint)
                    12 -> format12(subtable, codePoint)
                    else -> false
                }
            }
        }

        private fun format4(at: Int, codePoint: Int): Boolean {
            if (codePoint > 0xFFFF) return false
            val segments = u16(at + 6) / 2
            val ends = at + 14
            val starts = ends + segments * 2 + 2
            val deltas = starts + segments * 2
            val offsets = deltas + segments * 2
            for (s in 0 until segments) {
                if (codePoint > u16(ends + s * 2)) continue
                val start = u16(starts + s * 2)
                if (codePoint < start) return false
                val offset = u16(offsets + s * 2)
                val glyph = if (offset == 0) {
                    (codePoint + u16(deltas + s * 2)) and 0xFFFF
                } else {
                    val raw = u16(offsets + s * 2 + offset + (codePoint - start) * 2)
                    if (raw == 0) 0 else (raw + u16(deltas + s * 2)) and 0xFFFF
                }
                return glyph != 0
            }
            return false
        }

        private fun format12(at: Int, codePoint: Int): Boolean =
            (0 until buffer.getInt(at + 12)).any { group ->
                val record = at + 16 + group * 12
                codePoint in buffer.getInt(record)..buffer.getInt(record + 4)
            }

        fun hasFeature(tag: String): Boolean {
            val gsub = tables["GSUB"] ?: return false
            val list = gsub + u16(gsub + 6)
            return (0 until u16(list)).any { index ->
                String(ByteArray(4) { buffer.get(list + 2 + index * 6 + it) }, Charsets.US_ASCII) == tag
            }
        }
    }

    private companion object {
        /** Where Compose Multiplatform resources packs the files of module :resources. */
        const val ASSETS = "composeResources/io.github.zimbrel.qorvel.resources"
    }
}
