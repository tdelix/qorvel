package io.github.zimbrel.qorvel.tv.update

import io.github.zimbrel.qorvel.core.update.UpdateOffer
import java.io.File

/** Why a downloaded update is not handed to the installer; never an address nor a digest. */
enum class DownloadRefusal {
    /** The offer's size, SHA-256 or asset digest is malformed or out of bounds: nothing was requested. */
    INVALID_OFFER,
    /** Too little free space for the announced size, or the file could not be written. */
    NO_SPACE,
    NETWORK,
    SIZE_MISMATCH,
    DIGEST_MISMATCH,
    UNREADABLE_ARCHIVE,

    /** The archive's or the installed app's signing certificate is missing, multiple or rotated. */
    UNREADABLE_CERTIFICATE,
    OTHER_CERTIFICATE,
    OTHER_PACKAGE,
    OTHER_VERSION,
}

sealed interface UpdateDownload {
    /** [file] passed every check; it is the file to install, never downloaded again. */
    data class Verified(val file: File, val offer: UpdateOffer) : UpdateDownload

    data class Refused(val reason: DownloadRefusal) : UpdateDownload
}
