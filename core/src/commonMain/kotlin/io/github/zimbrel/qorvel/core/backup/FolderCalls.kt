package io.github.zimbrel.qorvel.core.backup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.RawSource
import kotlinx.io.Source
import kotlinx.io.buffered
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Asks the folders of the backups what may never be answered: a disk of the network whose server is off holds whoever asks for as long as it is, and nothing
 * can take that thread back. A folder that does not answer in time is as one that refuses, and is not asked again until what it was asked is over. The others
 * are asked meanwhile.
 *
 * One thing at a time is asked of a folder. What was given up does nothing more there, whenever it wakes: it cannot come after what is written later.
 *
 * There is to be one of these for all that asks the same folders, with [THREADS] threads in [context]: on fewer, a folder that is silent holds the others up.
 *
 * @param look how long a folder has to tell what is there.
 * @param whole how long it may go without anything done while it takes, or gives, whole files: a large one over a slow link takes what it takes.
 * @param grace how long what is under way has to end once nobody waits for it any more.
 */
class FolderCalls(private val context: CoroutineContext, private val look: Duration = LOOK, private val whole: Duration = WHOLE, private val grace: Duration = GRACE) {
    private enum class How {
        UNDER_WAY,

        /** Nobody waits for it any more, though it may still end in time. */
        LEFT,

        /** It did not end in time. */
        SILENT,
    }

    /** One thing that is asked, [asked] being it alone. */
    private data class Call(val asked: Any, val how: How)

    private val scope = CoroutineScope(context + SupervisorJob())

    /** By the folder it is asked of. */
    private val calls = MutableStateFlow<Map<Any, Call>>(emptyMap())

    /** What [act] gives of [folder], where it blocks. Throws [IOException] when it refuses, or is silent. */
    suspend fun <T> look(folder: BackupFolder, act: (BackupFolder) -> T): T = ask(folder, look, Duration.ZERO, act)

    /** The same for what goes through whole files, once the folder told what is there. It is given up as soon as nobody waits for it. */
    suspend fun <T> read(folder: BackupFolder, act: (BackupFolder) -> T): T {
        look(folder) { it.files() }
        return ask(folder, whole, Duration.ZERO, act)
    }

    /** The same for what changes the files there: it ends if it can, though nobody waits for it any more, and what it gave is returned even then. */
    suspend fun <T> write(folder: BackupFolder, act: (BackupFolder) -> T): T {
        look(folder) { it.files() }
        return ask(folder, whole, grace, act)
    }

    private suspend fun <T> ask(folder: BackupFolder, within: Duration, grace: Duration, act: (BackupFolder) -> T): T {
        val key = folder.key
        val token = take(folder, within)
        val steps = MutableStateFlow(0)
        val asked = scope.async { act(UntilGivenUp(folder, steps) { isActive }) }
        asked.invokeOnCompletion { calls.update { it - key } }
        var isInTime = false
        try {
            isInTime = asked.goesOnWithin(within, steps)
        } catch (e: CancellationException) {
            isInTime = grace > Duration.ZERO && withContext(NonCancellable) { asked.endsWithin(grace) }
            if (!isInTime) {
                giveUp(asked, key, Call(token, How.LEFT))
                throw e
            }
        }
        if (!isInTime) {
            giveUp(asked, key, Call(token, How.SILENT))
            // It may have ended just then.
            if (asked.isCancelled) throw IOException("the folder does not answer")
        }
        return withContext(NonCancellable) { asked.await() }
    }

    /** Whether it ends, each of its [steps] being done in [time]; what stopped is seen after twice that at most. */
    private suspend fun Deferred<*>.goesOnWithin(time: Duration, steps: StateFlow<Int>): Boolean {
        while (true) {
            val before = steps.value
            if (endsWithin(time)) return true
            if (steps.value == before) return false
        }
    }

    private suspend fun Deferred<*>.endsWithin(time: Duration): Boolean = withTimeoutOrNull(time) { join() } != null

    private fun giveUp(asked: Deferred<*>, key: Any, left: Call) {
        // Unless it just ended, and something else is asked there.
        calls.update { if (it[key]?.asked === left.asked) it + (key to left) else it }
        asked.cancel()
    }

    /** Waits for what is asked of [folder] already. */
    private suspend fun take(folder: BackupFolder, within: Duration): Any {
        val key = folder.key
        val token = Any()
        while (true) {
            val now = calls.value
            val held = now[key]
            when (held?.how) {
                null -> {
                    if (!folder.isOfTheApp && now.count { it.value.how != How.UNDER_WAY } >= MOST_HELD) throw IOException("too many folders do not answer")
                    if (calls.compareAndSet(now, now + (key to Call(token, How.UNDER_WAY)))) return token
                }
                How.UNDER_WAY -> calls.first { it[key] != held }
                How.LEFT -> withTimeoutOrNull(within) { calls.first { it[key] != held } } ?: calls.update { if (it[key] == held) it + (key to held.copy(how = How.SILENT)) else it }
                How.SILENT -> throw IOException("the folder does not answer")
            }
        }
    }

    /** [folder] for as long as [isWaitedFor]: only the files that were not whole yet are taken away afterwards. Each thing done there is one of [steps]. */
    private class UntilGivenUp(private val folder: BackupFolder, private val steps: MutableStateFlow<Int>, private val isWaitedFor: () -> Boolean) : BackupFolder {
        private val unfinished = mutableSetOf<String>()

        override val key get() = folder.key
        override val isOfTheApp get() = folder.isOfTheApp

        override fun files() = asking { folder.files() }

        override fun write(name: String, content: Source) = asking {
            unfinished += name
            folder.write(name, step(content))
        }

        override fun rename(from: String, to: String) = asking {
            folder.rename(from, to)
            unfinished -= from
        }

        override fun delete(name: String) = if (name in unfinished) folder.delete(name) else asking { folder.delete(name) }

        override fun read(name: String) = asking { step(folder.read(name)) }

        /** [content], each part of which is a step: the one before was taken as the next is asked for. */
        private fun step(content: Source): Source = object : RawSource by content {
            override fun readAtMostTo(sink: Buffer, byteCount: Long): Long = asking { content.readAtMostTo(sink, byteCount) }
        }.buffered()

        private fun <T> asking(act: () -> T): T = if (isWaitedFor()) act().also { steps.update { it + 1 } } else throw IOException("nobody waits for it any more")
    }

    companion object {
        /** That may be silent at once, besides that of the app. */
        private const val MOST_HELD = 4

        /** One for each of those, for that of the app, and for whichever is asked next. */
        const val THREADS = MOST_HELD + 4
        private val LOOK = 20.seconds
        private val WHOLE = 5.minutes
        private val GRACE = 5.seconds
    }
}
