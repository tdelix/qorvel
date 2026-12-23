package io.github.zimbrel.qorvel.tv.ui.text

import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.update_error_file
import io.github.zimbrel.qorvel.resources.update_error_network
import io.github.zimbrel.qorvel.resources.update_error_space
import io.github.zimbrel.qorvel.tv.update.DownloadRefusal
import org.jetbrains.compose.resources.StringResource

/** Why the update was not installed, in the user's words: what can be done of it, never the check that failed. */
internal fun refusalText(reason: DownloadRefusal): StringResource = when (reason) {
    DownloadRefusal.NETWORK -> Res.string.update_error_network
    DownloadRefusal.NO_SPACE -> Res.string.update_error_space
    DownloadRefusal.INVALID_OFFER,
    DownloadRefusal.SIZE_MISMATCH,
    DownloadRefusal.DIGEST_MISMATCH,
    DownloadRefusal.UNREADABLE_ARCHIVE,
    DownloadRefusal.UNREADABLE_CERTIFICATE,
    DownloadRefusal.OTHER_CERTIFICATE,
    DownloadRefusal.OTHER_PACKAGE,
    DownloadRefusal.OTHER_VERSION,
    -> Res.string.update_error_file
}

/** [bytes] in whole megabytes (10^6), rounded up: a size to show, never zero. */
internal fun megabytes(bytes: Long): Int = ((bytes + BYTES_PER_MB - 1) / BYTES_PER_MB).toInt()

private const val BYTES_PER_MB = 1_000_000L
