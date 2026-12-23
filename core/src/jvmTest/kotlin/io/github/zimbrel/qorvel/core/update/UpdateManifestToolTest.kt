package io.github.zimbrel.qorvel.core.update

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UpdateManifestToolTest {
    private val folder: File = Files.createTempDirectory("update-manifest-tool").toFile()

    @AfterTest
    fun clean() {
        folder.deleteRecursively()
    }

    @Test
    fun splitApksEachCarryingTheirOwnLibrariesAreSound() {
        val v7 = apk("qorvel-131.apk", Abi.ARMEABI_V7A, "lib/armeabi-v7a/libvlc.so", "classes.dex")
        val v8 = apk("qorvel-132.apk", Abi.ARM64_V8A, "lib/arm64-v8a/libvlc.so")
        assertEquals(emptyList(), check(v7, v8))
    }

    @Test
    fun anApkOfOneAbiCarryingAnotherIsAProblem() {
        val v7 = apk("qorvel-131.apk", Abi.ARMEABI_V7A, "lib/armeabi-v7a/libvlc.so", "lib/arm64-v8a/libvlc.so")
        val problems = check(v7)
        assertEquals(1, problems.size)
        assertTrue("lib/arm64-v8a" in problems.single())
    }

    @Test
    fun anApkWithoutAnyLibraryOfItsAbiIsAProblem() {
        val v8 = apk("qorvel-132.apk", Abi.ARM64_V8A, "classes.dex")
        assertTrue(check(v8).single().contains("without any lib/arm64-v8a"))
    }

    @Test
    fun anX86ApkInTheOutputFolderIsAProblem() {
        val v7 = apk("qorvel-131.apk", Abi.ARMEABI_V7A, "lib/armeabi-v7a/libvlc.so", "lib/x86/libvlc.so", "lib/x86_64/libvlc.so")
        assertTrue(check(v7).any { "lib/x86" in it })
        zip("qorvel-139.apk", "lib/x86/libvlc.so")
        val good = apk("qorvel-131.apk", Abi.ARMEABI_V7A, "lib/armeabi-v7a/libvlc.so")
        assertTrue(check(good).any { "qorvel-139.apk" in it && "x86" in it })
    }

    private fun zip(name: String, vararg entries: String): File = File(folder, name).also { file ->
        ZipOutputStream(file.outputStream()).use { out ->
            entries.forEach { out.putNextEntry(ZipEntry(it)); out.write(1); out.closeEntry() }
        }
    }

    private fun apk(name: String, abi: Abi, vararg entries: String): ManifestApk {
        val file = zip(name, *entries)
        val sha = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        return ManifestApk(abi.id, 130 + abi.digit, "0.0.13", name, file.length(), sha)
    }

    private fun check(vararg apks: ManifestApk): List<String> {
        val manifest = File(folder.parentFile, "${folder.name}.json").apply { writeText(UpdateManifestCheck.write(apks.toList())) }
        try {
            return UpdateManifestTool.check(manifest, folder)
        } finally {
            manifest.delete()
        }
    }
}
