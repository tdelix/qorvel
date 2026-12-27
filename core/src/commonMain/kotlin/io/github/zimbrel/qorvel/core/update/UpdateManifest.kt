package io.github.zimbrel.qorvel.core.update

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * `qorvel-update.json`, attached to every release next to its APKs (written by the release build).
 * Format 1: one [ManifestApk] per published APK.
 */
@Serializable
data class UpdateManifest(val format: Int, val apks: List<ManifestApk>) {
    companion object {
        const val FILE_NAME = "qorvel-update.json"
        const val FORMAT = 1

        /** The manifest [text] holds, or null when it is illegible or of another format than [FORMAT]. */
        fun parse(text: String): UpdateManifest? {
            val manifest = try {
                updateJson.decodeFromString(serializer(), text)
            } catch (_: SerializationException) {
                return null
            } catch (_: IllegalArgumentException) {
                return null
            }
            return manifest.takeIf { it.format == FORMAT }
        }
    }

    /** The APK of this ABI, if one is published whose `versionCode` agrees with it. */
    fun apkFor(abi: String): ManifestApk? = apks.firstOrNull { it.abi == abi && Abi.ofVersionCode(it.versionCode)?.id == abi }
}

/**
 * One published APK. [abi] is `universal` or an Android ABI name (`armeabi-v7a`, `arm64-v8a`), as
 * `Build.SUPPORTED_ABIS` lists them; [file] is the name of the release asset; [sha256] is the
 * lowercase hexadecimal SHA-256 of that file, as in the asset's `sha256:<hex>` digest.
 */
@Serializable
data class ManifestApk(
    val abi: String,
    val versionCode: Int,
    val versionName: String,
    val file: String,
    val size: Long,
    val sha256: String,
)

/** The GitHub API answers and the manifest: fields this version does not know are ignored. */
internal val updateJson = Json { ignoreUnknownKeys = true }
