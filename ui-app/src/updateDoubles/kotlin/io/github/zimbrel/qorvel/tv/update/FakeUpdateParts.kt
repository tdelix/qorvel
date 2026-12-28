package io.github.zimbrel.qorvel.tv.update

import android.content.Intent
import io.github.zimbrel.qorvel.core.update.UpdateOffer
import kotlinx.coroutines.CompletableDeferred
import java.io.File

internal val OFFER = UpdateOffer(
    versionCode = 20,
    versionName = "0.2.0",
    abi = "universal",
    apkUrl = "https://example.invalid/qorvel.apk",
    size = 41_500_000,
    sha256 = "a".repeat(64),
    assetDigest = null,
)

/** Records what is asked; each download answers the next of [answers], or waits on [gate] first. */
internal class FakeUpdateFiles(private vararg val answers: UpdateDownload) : UpdateFiles {
    val calls = mutableListOf<String>()
    var gate: CompletableDeferred<Unit>? = null
    var onClear: () -> Unit = {}
    val downloads get() = calls.count { it == "download" }

    override suspend fun download(offer: UpdateOffer): UpdateDownload {
        calls += "download"
        gate?.await()
        return answers[downloads - 1]
    }

    override suspend fun clear() {
        calls += "clear"
        onClear()
    }
}

/** Installs nothing: shows [confirmation] if any, waits on [gate] if any, then answers the next outcome. */
internal class FakeInstaller(private vararg val outcomes: InstallOutcome) : UpdateInstaller {
    val files = mutableListOf<File>()
    var confirmation: Intent? = null
    var gate: CompletableDeferred<Unit>? = null
    var staleDropped = 0

    override suspend fun install(file: File, onConfirmation: (Intent) -> Unit): InstallOutcome {
        files += file
        confirmation?.let(onConfirmation)
        gate?.await()
        return outcomes[files.size - 1]
    }

    override suspend fun abandonStale() {
        staleDropped++
    }
}

internal class FakePermission(var allowed: Boolean = true, var settings: Intent? = null) : InstallPermission {
    override fun granted(): Boolean = allowed
    override fun settingsIntent(): Intent? = settings
}

internal fun verified(name: String = "qorvel-20.apk") = UpdateDownload.Verified(File(name), OFFER)
