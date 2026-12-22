package io.github.zimbrel.qorvel.core.update

import kotlinx.serialization.json.Json

/** An APK of the output folder, as the check sees it: its size and the lowercase hexadecimal SHA-256 of its bytes. */
data class ApkFile(val size: Long, val sha256: String)

/**
 * Writes `qorvel-update.json` and checks one against the APKs it describes, with the very rules the update check
 * reads it by ([UpdateManifest.apkFor]): what this accepts is what an installed app can be offered.
 */
object UpdateManifestCheck {
    private val SHA256 = Regex("[0-9a-f]{64}")
    private val output = Json { prettyPrint = true }

    /**
     * The manifest of [apks], the universal APK first then by ABI, with nothing of the machine or the clock in it:
     * two builds of the same APKs give the same bytes.
     */
    fun write(apks: List<ManifestApk>): String {
        apks.forEach { require('/' !in it.file && '\\' !in it.file) { "file is a name, not a path: ${it.file}" } }
        val sorted = apks.sortedBy { Abi.ofVersionCode(it.versionCode)?.digit ?: Int.MAX_VALUE }
        return output.encodeToString(UpdateManifest.serializer(), UpdateManifest(UpdateManifest.FORMAT, sorted)) + "\n"
    }

    /** What is wrong between [manifestText] and the APKs of the output folder [files] (by name); empty when sound. */
    fun problems(manifestText: String, files: Map<String, ApkFile>): List<String> {
        val manifest = UpdateManifest.parse(manifestText) ?: return listOf("the manifest is illegible or not of format ${UpdateManifest.FORMAT}")
        val problems = mutableListOf<String>()
        if (manifest.apks.isEmpty()) problems += "the manifest lists no APK"
        manifest.apks.groupBy { it.abi }.filterValues { it.size > 1 }.keys.forEach { problems += "abi $it is listed more than once" }
        for (apk in manifest.apks) {
            val abi = Abi.ofVersionCode(apk.versionCode)
            when {
                apk.abi == Abi.X86.id || abi == Abi.X86 -> problems += "${apk.file}: the benchmark APK is never published"
                manifest.apkFor(apk.abi) == null -> problems += "${apk.file}: versionCode ${apk.versionCode} does not say abi ${apk.abi}, the update check would ignore it"
            }
            if (!SHA256.matches(apk.sha256)) problems += "${apk.file}: sha256 is not bare lowercase hexadecimal"
            val file = files[apk.file]
            when {
                file == null -> problems += "${apk.file}: no such APK in the output folder"
                file.size != apk.size -> problems += "${apk.file}: size ${apk.size} in the manifest, ${file.size} on disk"
                file.sha256 != apk.sha256 -> problems += "${apk.file}: sha256 differs from the file's"
            }
        }
        val cited = manifest.apks.map { it.file }.toSet()
        (files.keys - cited).sorted().forEach { problems += "$it: in the output folder, not in the manifest" }
        return problems
    }
}
