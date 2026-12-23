package io.github.zimbrel.qorvel.core.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UpdateManifestTest {

    @Test
    fun formatOneReadsEveryApkAndIgnoresUnknownFields() {
        val manifest = UpdateManifest.parse(
            """
            {"format": 1, "publishedBy": "ci", "apks": [
              {"abi": "arm64-v8a", "versionCode": 32, "versionName": "0.0.3", "file": "qorvel-0.0.3-arm64-v8a.apk",
               "size": 1234, "sha256": "$SHA", "extra": true},
              {"abi": "armeabi-v7a", "versionCode": 31, "versionName": "0.0.3", "file": "qorvel-0.0.3-armeabi-v7a.apk",
               "size": 1200, "sha256": "$SHA"}
            ]}
            """.trimIndent(),
        )

        assertEquals(
            listOf(
                ManifestApk("arm64-v8a", 32, "0.0.3", "qorvel-0.0.3-arm64-v8a.apk", 1234, SHA),
                ManifestApk("armeabi-v7a", 31, "0.0.3", "qorvel-0.0.3-armeabi-v7a.apk", 1200, SHA),
            ),
            manifest?.apks,
        )
    }

    @Test
    fun unknownFormatIsNoManifest() {
        assertNull(UpdateManifest.parse("""{"format": 2, "apks": []}"""))
    }

    @Test
    fun truncatedJsonIsNoManifest() {
        assertNull(UpdateManifest.parse("""{"format": 1, "apks": [{"abi": "arm64"""))
    }

    @Test
    fun anyOtherTextIsNoManifest() {
        assertNull(UpdateManifest.parse("<html>Not Found</html>"))
        assertNull(UpdateManifest.parse("""{"format": 1}"""))
    }

    private companion object {
        val SHA = "ab".repeat(32)
    }
}
