package io.github.zimbrel.qorvel.core.profile

import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.profile.ProfileStore.Companion.tellMadeAdult
import io.github.zimbrel.qorvel.core.sync.Outbox
import kotlin.uuid.Uuid

/**
 * Adds an adult's profile when none is left: two devices, neither knowing of the other, each deleted the one that the other kept. It is the profile
 * of a first launch, without a PIN, and the other devices are told of it. A deleted one never comes back, so it is a new one, whose identifier the
 * deletions give: the devices that find themselves without an adult for the same reason add one together, not one each. In the transaction that
 * applies the deletions.
 *
 * All there is of that choice is here.
 */
internal fun QorvelDatabase.keepAnAdult(atMillis: Long) {
    if (profileQueries.selectAll().executeAsList().any { !it.is_child }) return
    val deleted = overlaySetQueries.selectElements(OverlayRecord.DeletedProfiles.encode()).executeAsList().sorted()
    // None was: the first launch is still to add its own.
    if (deleted.isEmpty()) return
    val id = Uuid.fromByteArray(sha256(deleted.joinToString("\n").encodeToByteArray()).copyOf(Uuid.SIZE_BYTES)).toString()
    Outbox(this).noting(SharedRecord.Profile(id), atMillis = atMillis) { profileQueries.insert(id, DEFAULT_PROFILE_NAME, atMillis, atMillis) }
    tellMadeAdult(id, atMillis)
}
