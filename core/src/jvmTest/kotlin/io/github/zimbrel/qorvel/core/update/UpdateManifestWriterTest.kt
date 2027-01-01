package io.github.zimbrel.qorvel.core.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class UpdateManifestWriterTest {

    @Test
    fun theTextReadsBackAsWrittenInTheOrderOfTheAbis() {
        val written = UpdateManifestCheck.write(listOf(V8, UNIVERSAL, V7))

        val parsed = UpdateManifest.parse(written)
        assertEquals(listOf(UNIVERSAL, V7, V8), parsed?.apks)
        parsed!!.apks.forEach { assertEquals(Abi.entries.first { abi -> abi.id == it.abi }.digit, it.versionCode % 10) }
    }

    @Test
    fun theSameEntriesGiveTheSameTextByteForByte() {
        assertEquals(UpdateManifestCheck.write(listOf(UNIVERSAL, V8)), UpdateManifestCheck.write(listOf(V8, UNIVERSAL)))
    }

    @Test
    fun theFileIsANameWithoutADirectory() {
        assertFailsWith<IllegalArgumentException> { UpdateManifestCheck.write(listOf(UNIVERSAL.copy(file = "build/qorvel-130.apk"))) }
    }

    private companion object {
        val UNIVERSAL = ManifestApk("universal", 130, "0.0.13", "qorvel-130.apk", 1000, "ab".repeat(32))
        val V7 = ManifestApk("armeabi-v7a", 131, "0.0.13", "qorvel-131.apk", 700, "cd".repeat(32))
        val V8 = ManifestApk("arm64-v8a", 132, "0.0.13", "qorvel-132.apk", 800, "ef".repeat(32))
    }
}
