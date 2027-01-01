package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.overlay.DEVICE_NAME
import io.github.zimbrel.qorvel.core.overlay.DeviceIdentity
import io.github.zimbrel.qorvel.core.overlay.STOPPED_AT
import io.github.zimbrel.qorvel.core.overlay.SharedRecord

/** Names the other device of the household that stopped what is resumed, from what it said of it; [identity] is this device. */
internal class StoppedElsewhere(private val database: QorvelDatabase, private val identity: DeviceIdentity?) {
    /** [resumes] with that name, where it is of another device that they are; in a transaction. */
    fun named(resumes: Map<SharedRecord.Resume, MovieResume>): Map<SharedRecord.Resume, MovieResume> {
        val own = identity?.id ?: return resumes
        val records = resumes.keys.associateBy { it.encode() }
        val names = records.keys.chunked(ChannelStore.KEYS_AT_ONCE).flatMap { some ->
            // What this device stopped since is not of the one that is told there: its date tells.
            val told = database.overlayFieldQueries.selectFieldAmong(some, STOPPED_AT).executeAsList()
                .filter { it.device_id != own && it.value_integer == resumes.getValue(records.getValue(it.record_id)).updatedAt }.mapTo(mutableSetOf()) { it.record_id }
            if (told.isEmpty()) emptyList() else {
                val given = database.overlayFieldQueries.selectFieldAmong(told, DEVICE_NAME).executeAsList().associate { it.record_id to it.value_text }
                told.map { records.getValue(it) to given[it].orEmpty() }
            }
        }.toMap()
        return resumes.mapValues { (record, resume) -> names[record]?.let { resume.copy(stoppedOn = it) } ?: resume }
    }
}
