package io.github.zimbrel.qorvel.core.backup

import io.github.zimbrel.qorvel.core.catchup.deviceTimeZone
import io.github.zimbrel.qorvel.core.catchup.wallTimeAt
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import io.github.zimbrel.qorvel.core.vault.untilDone
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.merge
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.Source
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Where backups are kept, by name. Every call blocks, and throws [IOException] when it cannot be done. */
interface BackupFolder {
    /** The files there, each with the time it was last written. */
    fun files(): Map<String, Instant>

    /** Writes the file [name], in the place of any other of that name. All of it is on the storage once this returns. */
    fun write(name: String, content: Source)

    /** Gives the file [from] the name [to], in the place of any other of that name, in one step. */
    fun rename(from: String, to: String)

    fun delete(name: String)

    /** What the file [name] holds; the caller closes it. */
    fun read(name: String): Source
}

/** The backup that is kept up to date: [writtenAt] is null as long as there is none, [failure] what stopped the last one. */
data class AutomaticBackupState(val writtenAt: Instant? = null, val failure: Failure? = null) {
    enum class Failure {
        /** There is no folder, or it takes nothing: it is full, gone or closed to the app. */
        FOLDER,

        /** The clock of the device is wrong, or that of the storage it was last measured against. */
        CLOCK,

        /** There is more to keep than a backup holds. */
        TOO_LARGE,

        /** There is a vault, but this device lost the keys that open it: no backup is written any more. */
        UNREADABLE,
    }
}

/**
 * Keeps in [folder] a backup of the vault, written again after each change, and the last one of each of the former days, seven at most. A file takes
 * its place once it is whole: whatever stops the writing, the one before is still there.
 *
 * Nothing runs but [run], which is to be called while the app is in front of the user, and stops with it. What changed just before is written the next time.
 *
 * @param deviceId names the files: several devices may share one folder.
 */
class AutomaticBackup(
    private val database: QorvelDatabase,
    private val backup: VaultBackup,
    private val settings: DeviceSettingStore,
    deviceId: String,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
    private val folder: () -> BackupFolder?,
) {
    private val name = nameOf(deviceId)
    private val current = "$name$EXTENSION"
    private val written = "$name.new"
    private val daily = Regex(Regex.escape(name) + "-\\d{4}-\\d{2}-\\d{2}" + Regex.escape(EXTENSION))

    private val _state = MutableStateFlow(AutomaticBackupState())
    val state: StateFlow<AutomaticBackupState> = _state.asStateFlow()

    /**
     * Writes a backup [SPACING] after a change, with all that changed by then, and never sooner after the one before. Never returns. To be called again
     * once the folder is another one: what is there is then looked at anew.
     */
    suspend fun run() {
        _state.value = AutomaticBackupState(writtenAt())
        changes().conflate().collect {
            delay(SPACING)
            while (true) {
                val failure = writeIfChanged()
                _state.value = AutomaticBackupState(writtenAt(), failure)
                // More of the same is as large, and lost keys do not come back: only a change can help.
                if (failure == null || failure == AutomaticBackupState.Failure.TOO_LARGE || failure == AutomaticBackupState.Failure.UNREADABLE) break
                delay(RETRY)
            }
        }
    }

    /** Now, then after each write to what a backup holds; more often than it changes, which the state itself then tells. */
    private fun changes() = merge(
        database.outboxQueries.selectUndated(0, 1).changes(),
        database.overlayFieldQueries.selectAll().changes(),
        database.overlaySetQueries.selectAll().changes(),
        // A source whose list was just read for the first time is to be told from then on.
        database.sourceQueries.selectAll().changes(),
        database.keyringQueries.selectLatest().changes(),
    )

    private suspend fun writtenAt(): Instant? = untilDone(ioContext) { attempt { it.files()[current] } }

    private suspend fun writeIfChanged(): AutomaticBackupState.Failure? {
        // The same one to the end, even if the user chooses another one meanwhile.
        val folder = untilDone(ioContext) { attempt { it } }
        val files = untilDone(ioContext) { attempt(folder) { it.files() } } ?: return AutomaticBackupState.Failure.FOLDER
        // Of that very file: another folder, or a write undone by a power cut, leaves an older one of the same name.
        val known = untilDone(ioContext) { settings.get(SETTING_KEY) }?.split(BY, limit = 2)?.takeIf { it.last() == files[current]?.stamp() }?.first()
        val content = Buffer()
        val exported = backup.exportChanged(content, known)
        return when (exported.outcome) {
            null -> null
            ExportOutcome.NoVault -> AutomaticBackupState.Failure.UNREADABLE.takeIf { untilDone(ioContext) { database.vaultQueries.selectOne().executeAsOneOrNull() } != null }
            ExportOutcome.ClockRefused -> AutomaticBackupState.Failure.CLOCK
            ExportOutcome.TooLarge -> AutomaticBackupState.Failure.TOO_LARGE
            is ExportOutcome.Done -> untilDone(ioContext) {
                val isWritten = attempt(folder) { it.replaceWith(content) } != null
                if (isWritten) {
                    settings.put(SETTING_KEY, checkNotNull(exported.digest) + BY + attempt(folder) { it.files()[current]?.stamp() }.orEmpty())
                    attempt(folder) { it.forgetOldest() }
                }
                if (isWritten) null else AutomaticBackupState.Failure.FOLDER
            }
        }
    }

    private fun BackupFolder.replaceWith(content: Source) {
        try {
            write(written, content)
            val former = files()[current]?.let(::dayOf)
            if (former != null && former != dayOf(clock.now())) rename(current, "$name-$former$EXTENSION")
            rename(written, current)
        } catch (e: IOException) {
            attempt(this) { it.delete(written) }
            throw e
        }
    }

    private fun Instant.stamp(): String = toEpochMilliseconds().toString()

    /** By their number and not by their age: a clock that is wrong for a while would have them all go. */
    private fun BackupFolder.forgetOldest() = files().keys.filter(daily::matches).sortedDescending().drop(DAYS).forEach(::delete)

    /** What [use] gives, null when the folder is not there or refuses. */
    private fun <T : Any> attempt(use: (BackupFolder) -> T?): T? = attempt(folder(), use)

    private fun <T : Any> attempt(folder: BackupFolder?, use: (BackupFolder) -> T?): T? = try {
        folder?.let(use)
    } catch (_: IOException) {
        null
    }

    companion object {
        const val EXTENSION = ".qorvel"
        val SPACING = 30.seconds
        val RETRY = 5.minutes

        /** The digest of the state that the last file holds, and the time that file was written. */
        internal const val SETTING_KEY = "automatic_backup"
        private const val BY = "@"
        private const val DAYS = 7
        private const val NAMED = 8

        /** What the names of the backups of a device start with. */
        internal fun nameOf(deviceId: String) = "qorvel-" + deviceId.take(NAMED)
    }
}

/** The day [at] is in on the clock of the device, as the names of the files write it. */
internal fun dayOf(at: Instant): String {
    val day = checkNotNull(wallTimeAt(at, deviceTimeZone()) ?: wallTimeAt(at, "GMT"))
    return listOf(day.year.toString().padStart(4, '0'), day.month.twoDigits(), day.day.twoDigits()).joinToString("-")
}

private fun Int.twoDigits() = toString().padStart(2, '0')
