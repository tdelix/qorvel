package io.github.zimbrel.qorvel.core.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UpdateManifestCheckTest {

    @Test
    fun aCompleteManifestHasNoProblem() {
        assertEquals(emptyList(), UpdateManifestCheck.problems(manifest(UNIVERSAL), files(UNIVERSAL)))
        val both = listOf(V7, V8)
        assertEquals(emptyList(), UpdateManifestCheck.problems(manifest(*both.toTypedArray()), files(*both.toTypedArray())))
    }

    @Test
    fun anEntryWhoseFileIsMissingIsNamed() {
        val problems = UpdateManifestCheck.problems(manifest(V7, V8), files(V7))
        assertEquals(1, problems.size)
        assertTrue(V8.file in problems.single())
    }

    @Test
    fun aDigestOrASizeThatDoesNotMatchTheFileIsAProblem() {
        val wrongDigest = UNIVERSAL.copy(sha256 = "cd".repeat(32))
        assertEquals(1, UpdateManifestCheck.problems(manifest(wrongDigest), files(UNIVERSAL)).size)
        val wrongSize = UNIVERSAL.copy(size = UNIVERSAL.size + 1)
        assertEquals(1, UpdateManifestCheck.problems(manifest(wrongSize), files(UNIVERSAL)).size)
    }

    @Test
    fun anUnknownFormatIsAProblemNotAnException() {
        val problems = UpdateManifestCheck.problems("""{"format": 2, "apks": []}""", files(UNIVERSAL))
        assertEquals(1, problems.size)
        assertEquals(1, UpdateManifestCheck.problems("not json", emptyMap()).size)
    }

    @Test
    fun aVersionCodeThatDoesNotSayTheAbiIsAProblem() {
        val wrong = V8.copy(versionCode = 130)
        val problems = UpdateManifestCheck.problems(manifest(wrong), files(wrong))
        assertEquals(1, problems.size)
        assertTrue(wrong.file in problems.single())
    }

    @Test
    fun theBenchmarkApkNeverEntersTheManifest() {
        val bench = UNIVERSAL.copy(abi = "x86", versionCode = 139, file = "bench.apk")
        assertTrue(UpdateManifestCheck.problems(manifest(bench), files(bench)).isNotEmpty())
        val nine = UNIVERSAL.copy(versionCode = 139)
        assertTrue(UpdateManifestCheck.problems(manifest(nine), files(nine)).isNotEmpty())
    }

    @Test
    fun anApkTheManifestDoesNotCiteIsAProblem() {
        val problems = UpdateManifestCheck.problems(manifest(V7), files(V7, V8))
        assertEquals(1, problems.size)
        assertTrue(V8.file in problems.single())
    }

    @Test
    fun aRepeatedAbiIsAProblem() {
        val twin = V7.copy(file = "other.apk")
        assertTrue(UpdateManifestCheck.problems(manifest(V7, twin), files(V7, twin)).isNotEmpty())
    }

    @Test
    fun aDigestNotInBareLowercaseHexIsAProblem() {
        val upper = UNIVERSAL.copy(sha256 = UNIVERSAL.sha256.uppercase())
        assertTrue(UpdateManifestCheck.problems(manifest(upper), files(UNIVERSAL)).isNotEmpty())
        val prefixed = UNIVERSAL.copy(sha256 = "sha256:" + UNIVERSAL.sha256)
        assertTrue(UpdateManifestCheck.problems(manifest(prefixed), files(UNIVERSAL)).isNotEmpty())
    }

    @Test
    fun theCurrentReaderChoosesTheEntryTheCheckAccepted() {
        val parsed = UpdateManifest.parse(UpdateManifestCheck.write(listOf(UNIVERSAL, V8, V7)))!!
        assertEquals(V8, parsed.apkFor("arm64-v8a"))
        assertEquals(UNIVERSAL, parsed.apkFor("universal"))
    }

    private fun manifest(vararg apks: ManifestApk) = UpdateManifestCheck.write(apks.toList())

    private fun files(vararg apks: ManifestApk) = apks.associate { it.file to ApkFile(it.size, it.sha256) }

    private companion object {
        val UNIVERSAL = ManifestApk("universal", 130, "0.0.13", "qorvel-130.apk", 1000, "ab".repeat(32))
        val V7 = ManifestApk("armeabi-v7a", 131, "0.0.13", "qorvel-131.apk", 700, "cd".repeat(32))
        val V8 = ManifestApk("arm64-v8a", 132, "0.0.13", "qorvel-132.apk", 800, "ef".repeat(32))
    }
}
