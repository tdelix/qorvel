package io.github.zimbrel.qorvel.core.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The fields the update check reads from a release of the GitHub REST API; the others are ignored. */
@Serializable
internal data class GitHubRelease(
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAsset> = emptyList(),
)

@Serializable
internal data class GitHubAsset(
    val name: String,
    @SerialName("browser_download_url") val downloadUrl: String,
    /** `sha256:<hex>`, null for an asset uploaded before GitHub computed digests. */
    val digest: String? = null,
)
