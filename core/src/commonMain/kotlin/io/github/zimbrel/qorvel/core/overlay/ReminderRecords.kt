package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.db.Reminder
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** The SHA-256 of [text] in UTF-8, in small hexadecimal digits. By the platform: a reminder is set before the library of the vault is ever loaded. */
internal expect fun sha256Hex(text: String): String

internal fun Reminder.content() = ReminderContent(channel_key, start, stop, title, in_guide, created_at)

/** What the other devices call this reminder: its own identifier is of this device. */
internal fun Reminder.record() = content().recordOf(profile_id, source_id)

internal fun ReminderContent.recordOf(profileId: String, sourceId: String) = SharedRecord.Reminder(profileId, sourceId, sha256Hex(identity(sourceId)))

internal fun QorvelDatabase.insert(reminder: Reminder) =
    reminder.run { reminderQueries.insert(id, profile_id, source_id, channel_key, start, stop, title, in_guide, created_at) }

/** In a transaction: the row of [record], null without any. */
internal fun QorvelDatabase.reminderOf(record: SharedRecord.Reminder): Reminder? =
    reminderQueries.selectByProfile(record.profileId).executeAsList().firstOrNull { it.source_id == record.sourceId && it.record() == record }

/** Whether a programme that ended at [stop] is so long over at [now] that no device has anything to tell of it: well after the latest it may have been moved to. */
internal fun isLongOver(stop: Long, now: Instant): Boolean = now >= Instant.fromEpochMilliseconds(stop) + 1.days

/**
 * In a transaction: forgets what was told of the reminders that are long over at [now]. Nobody is told. Where nothing says when one ends, as for one that was
 * taken off by a device that had not told of it, the date of its last change does.
 */
internal fun QorvelDatabase.forgetPastReminders(now: Instant) = fieldsByRecord(SharedRecord.Reminder.PREFIX).forEach { (record, fields) ->
    val stop = (fields[STOP]?.value as? OverlayValue.Integer)?.value
    val isOver = if (stop != null) isLongOver(stop, now) else fields.values.all { now - Instant.fromEpochMilliseconds(it.hlc.physicalMillis) >= LONGEST_AHEAD }
    if (isOver) fields.keys.forEach { overlayFieldQueries.deleteField(record.encode(), it) }
}

/** No guide goes further. */
private val LONGEST_AHEAD = 30.days
