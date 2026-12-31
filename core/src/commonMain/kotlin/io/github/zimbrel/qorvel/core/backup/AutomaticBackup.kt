package io.github.zimbrel.qorvel.core.backup

import io.github.zimbrel.qorvel.core.catchup.deviceTimeZone
import io.github.zimbrel.qorvel.core.catchup.wallTimeAt
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import io.github.zimbrel.qorvel.core.vault.untilDone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.Source
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Where backups are kept, by name. Every call blocks, for long when that is on a network or on a disk that sleeps, and throws [IOException] when it cannot be done. */
interface BackupFolder {
    /** The same for whatever stands for the same folder. */
    val key: Any get() = this

    /** Whether it is that of the app, which is always there to go back to. */
    val isOfTheApp: Boolean get() = false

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

        /** Something else, that nobody foresaw: the database is locked, for one. */
        OTHER,
    }
}

/**
 * Keeps in [folder] a backup of the vault, written again after each change, and the last one of each of the former days, seven at most. A file takes
 * its place once it is whole: whatever stops the writing, the one before is still there.
 *
 * Nothing runs but [run], which is to be called while the app is in front of the user, and stops with it. What changed just before is written the next time.
 *
 * @param deviceId names the files: several devices may share one folder.
 * @param calls what asks the folder, the same for all that asks it, and not where the database is read, which all the rest of the app waits for.
 * @param isPlaying whether something plays, which the state is not to be read beside, now then as it changes.
 * @param failure what stopped the last one before this was made.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AutomaticBackup(
    private val database: QorvelDatabase,
    private val backup: VaultBackup,
    private val settings: DeviceSettingStore,
    deviceId: String,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
    private val folder: () -> BackupFolder?,
    private val calls: FolderCalls,
    private val isPlaying: Flow<Boolean> = flowOf(false),
    failure: AutomaticBackupState.Failure? = null,
) {
    private val name = nameOf(deviceId)
    private val current = "$name$EXTENSION"
    private val written = "$name.new"
    private val daily = Regex(Regex.escape(name) + "-\\d{4}-\\d{2}-\\d{2}" + Regex.escape(EXTENSION))

    private val _state = MutableStateFlow(AutomaticBackupState(failure = failure))
    val state: StateFlow<AutomaticBackupState> = _state.asStateFlow()

    /** The [BackupFolder.key] of the one that [run] began with, null before. */
    private var followed: Any? = null

    /**
     * Writes a backup [SPACING] after a change, with all that changed by then, and never sooner after the one before; [WATCHED_SPACING] after it when nothing
     * changed but what was watched, and how far. While something plays, what the user did waits for [LONGEST_WAIT] at most, and the rest for its end. Never returns.
     * To be called again once the folder is another one: what is there is then looked at anew. What stopped the last one goes on being told until the next write tells otherwise,
     * and what nobody foresaw is told as well, then thrown.
     */
    suspend fun run() = try {
        keep()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        _state.update { it.copy(failure = AutomaticBackupState.Failure.OTHER) }
        throw e
    }

    private suspend fun keep() {
        val key = currentFolder()?.key
        // What a folder refused says nothing of another one.
        val isElsewhere = followed != null && followed != key
        followed = key
        val failure = _state.value.failure.takeUnless { isElsewhere && it == AutomaticBackupState.Failure.FOLDER }
        _state.value = AutomaticBackupState(writtenAt(), failure)
        coroutineScope {
            val changes = changes().conflate().produceIn(this)
            var next: Duration? = null
            while (true) {
                next.let { if (it == null) changes.receive() else withTimeoutOrNull(it) { changes.receive() } }
                delay(SPACING)
                next = write()
            }
        }
    }

    /** Writes it, again until it is done; when it is to be looked at next even if nothing else changes, null for never. */
    private suspend fun write(): Duration? {
        while (true) {
            val outcome = writeIfChanged(isQuiet = waitForQuiet())
            _state.value = AutomaticBackupState(writtenAt(), outcome.failure)
            // More of the same is as large, and lost keys do not come back: only a change can help.
            if (outcome.failure != AutomaticBackupState.Failure.FOLDER && outcome.failure != AutomaticBackupState.Failure.CLOCK) return outcome.next
            delay(RETRY)
        }
    }

    /** Whether nothing plays, waited for: from one channel to the next something does. */
    private suspend fun waitForQuiet(): Boolean =
        !isPlaying.first() || withTimeoutOrNull(LONGEST_WAIT) { isPlaying.mapLatest { plays -> if (!plays) delay(SETTLED); plays }.first { !it } } != null

    /** What stopped a backup, if anything did, and how long what is left out of it waits, null when nothing is. */
    private class Outcome(val failure: AutomaticBackupState.Failure? = null, val next: Duration? = null)

    /** Now, then after each write to what a backup holds; more often than it changes, which the state itself then tells. */
    private fun changes() = merge(
        database.outboxQueries.selectUndated(0, 1).changes(),
        database.overlayFieldQueries.selectAll().changes(),
        database.overlaySetQueries.selectAll().changes(),
        // A source whose list was just read for the first time is to be told from then on.
        database.sourceQueries.selectAll().changes(),
        database.keyringQueries.selectLatest().changes(),
    )

    private suspend fun writtenAt(): Instant? {
        val folder = currentFolder()
        return asking { folder?.let { calls.look(it) { files -> files.files()[current] } } }
    }

    private suspend fun currentFolder(): BackupFolder? = untilDone(ioContext) {
        try {
            folder()
        } catch (_: IOException) {
            null
        }
    }

    private suspend fun writeIfChanged(isQuiet: Boolean): Outcome {
        // The same one to the end, even if the user chooses another one meanwhile.
        val folder = currentFolder()
        val files = asking { folder?.let { calls.look(it, BackupFolder::files) } } ?: return Outcome(AutomaticBackupState.Failure.FOLDER)
        val at = files[current]
        // Of that very file: another folder, or a write undone by a power cut, leaves an older one of the same name.
        val known = untilDone(ioContext) { settings.get(SETTING_KEY) }?.split(BY)?.takeIf { it.size == PARTS && it.last() == at?.stamp() }?.let { BackupDigest(it[0], it[1]) }
        // A clock that was set back is not to hold it for longer.
        val left = if (at == null) Duration.ZERO else (at + WATCHED_SPACING - clock.now()).coerceIn(Duration.ZERO, WATCHED_SPACING)
        val content = Buffer()
        val exported = backup.exportChanged(content, known, isWatchedDue = isQuiet && left == Duration.ZERO)
        return when (exported.outcome) {
            null -> Outcome(next = left.takeIf { exported.digest != known })
            ExportOutcome.NoVault -> Outcome(AutomaticBackupState.Failure.UNREADABLE.takeIf { untilDone(ioContext) { database.vaultQueries.selectOne().executeAsOneOrNull() } != null })
            ExportOutcome.ClockRefused -> Outcome(AutomaticBackupState.Failure.CLOCK)
            ExportOutcome.TooLarge -> Outcome(AutomaticBackupState.Failure.TOO_LARGE)
            is ExportOutcome.Done -> {
                val stamp = asking { folder?.let { calls.write(it) { files -> files.keep(content) } } } ?: return Outcome(AutomaticBackupState.Failure.FOLDER)
                val digest = checkNotNull(exported.digest)
                untilDone(ioContext) { settings.put(SETTING_KEY, listOf(digest.all, digest.butWatched, stamp).joinToString(BY)) }
                Outcome()
            }
        }
    }

    /** The time it was written at, as the folder has it; empty when it does not say. */
    private fun BackupFolder.keep(content: Source): String {
        replaceWith(content)
        val stamp = attempt { files()[current]?.stamp() }.orEmpty()
        attempt { forgetOldest() }
        return stamp
    }

    private fun BackupFolder.replaceWith(content: Source) {
        try {
            write(written, content)
            val former = files()[current]?.let(::dayOf)
            if (former != null && former != dayOf(clock.now())) rename(current, "$name-$former$EXTENSION")
            rename(written, current)
        } catch (e: IOException) {
            attempt { delete(written) }
            throw e
        }
    }

    private fun Instant.stamp(): String = toEpochMilliseconds().toString()

    /** By their number and not by their age: a clock that is wrong for a while would have them all go. */
    private fun BackupFolder.forgetOldest() = files().keys.filter(daily::matches).sortedDescending().drop(DAYS).forEach(::delete)

    /** What [act] gives, null when the folder refuses. */
    private inline fun <T : Any> attempt(act: () -> T?): T? = try {
        act()
    } catch (_: IOException) {
        null
    }

    /** The same of what waits for the folder. */
    private suspend fun <T : Any> asking(act: suspend () -> T?): T? = attempt { act() }

    companion object {
        const val EXTENSION = ".qorvel"
        val SPACING = 30.seconds
        val RETRY = 5.minutes

        /** Between two backups that only tell apart what was watched. */
        val WATCHED_SPACING = 1.hours

        /** For the end of what plays: a channel may do so for as long as the app is open. */
        val LONGEST_WAIT = 15.minutes
        private val SETTLED = 10.seconds

        /** The two digests of the state that the last file holds, and the time that file was written. */
        internal const val SETTING_KEY = "automatic_backup"
        private const val BY = "@"
        private const val PARTS = 3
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
