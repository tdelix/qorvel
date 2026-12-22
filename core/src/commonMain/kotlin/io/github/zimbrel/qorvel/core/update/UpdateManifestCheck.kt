package io.github.zimbrel.qorvel.core.update

import kotlinx.serialization.json.Json

/**
 * An APK of the output folder, as the check sees it: its size, the lowercase hexadecimal SHA-256 of its bytes and the ABIs
 * of the native libraries it carries (`lib/<abi>/` in the archive), or null when the archive was not read.
 */
data class ApkFile(val size: Long, val sha256: String, val nativeAbis: Set<String>? = null)

/**
 * Writes `qorvel-update.json` and checks one against the APKs it describes, with the very rules the update check
 * reads it by ([UpdateManifest.apkFor]): what this accepts is what an installed app can be offered.
 */
object UpdateManifestCheck {
    private val SHA256 = Regex("[0-9a-f]{64}")

    /** The largest `armeabi-v7a` APK, in bytes (80 million, what a browser shows as 80 MB, not 80 MiB). */
    const val ARMEABI_V7A_MAX_BYTES = 80_000_000L

    /**
     * The ceiling of the update download (256 MiB, `UpdateDownloader.MAX_APK_BYTES`) less a margin of 16 MiB: an APK past it
     * would be offered to nobody, without a message.
     */
    const val DOWNLOAD_MAX_BYTES = (256L - 16) * 1024 * 1024

    /** The size an APK of each published ABI may reach; an ABI missing here has no limit but the download's. */
    val SIZE_LIMITS: Map<Abi, Long> = mapOf(Abi.ARMEABI_V7A to ARMEABI_V7A_MAX_BYTES)

    private val X86_LIBRARIES = setOf(Abi.X86.id, "x86_64")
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
        if (manifest.apks.map { it.versionCode / 10 }.distinct().size > 1) {
            problems += "the APKs are not of one version number: versionCodes ${manifest.apks.map { it.versionCode }.sorted().joinToString()}"
        }
        manifest.apks.groupBy { it.versionCode }.filterValues { it.size > 1 }.keys.forEach { problems += "versionCode $it is listed more than once" }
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
            if (file != null) problems += sizeProblems(apk, abi, file)
        }
        val cited = manifest.apks.map { it.file }.toSet()
        (files.keys - cited).sorted().forEach { name ->
            problems += "$name: in the output folder, not in the manifest"
            if (files.getValue(name).nativeAbis.orEmpty().any { it in X86_LIBRARIES }) problems += "$name: carries x86 libraries, never published"
        }
        return problems
    }

    private fun sizeProblems(apk: ManifestApk, abi: Abi?, file: ApkFile): List<String> {
        val problems = mutableListOf<String>()
        val limit = SIZE_LIMITS[abi]
        if (limit != null && file.size > limit) problems += "${apk.file}: ${apk.abi} APK of ${file.size} bytes, over ${limit}"
        if (file.size > DOWNLOAD_MAX_BYTES) problems += "${apk.file}: ${apk.abi} APK of ${file.size} bytes, over the download's ceiling of $DOWNLOAD_MAX_BYTES"
        val carried = file.nativeAbis ?: return problems
        if (abi == Abi.ARMEABI_V7A || abi == Abi.ARM64_V8A) {
            val others = carried - abi.id
            if (others.isNotEmpty()) problems += "${apk.file}: ${apk.abi} APK that also carries lib/${others.sorted().joinToString(", lib/")}"
            if (abi.id !in carried) problems += "${apk.file}: ${apk.abi} APK without any lib/${abi.id}"
        } else if (carried.any { it in X86_LIBRARIES } && abi != Abi.UNIVERSAL) {
            problems += "${apk.file}: carries x86 libraries, never published"
        }
        return problems
    }
}
