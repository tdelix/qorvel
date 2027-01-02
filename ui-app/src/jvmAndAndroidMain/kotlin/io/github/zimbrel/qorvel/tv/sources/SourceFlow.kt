package io.github.zimbrel.qorvel.tv.sources

import androidx.compose.runtime.snapshots.Snapshot
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.MovieStore
import io.github.zimbrel.qorvel.core.db.SeriesStore
import io.github.zimbrel.qorvel.core.db.Source
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.log.Journal
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.refresh.AddedSource
import io.github.zimbrel.qorvel.core.refresh.ImportResult
import io.github.zimbrel.qorvel.core.refresh.SetAside
import io.github.zimbrel.qorvel.core.refresh.SourceImporter
import io.github.zimbrel.qorvel.core.refresh.SourceSetup
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.SourceReaders
import io.github.zimbrel.qorvel.core.sources.typedSecrets
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.minutes

/** A source as the screens name it, with why the app does not open it by itself, if it does not ([aside]). */
data class SavedSource(val id: String, val name: String, val aside: SetAside? = null)

sealed interface SourceProgress {
    /** The entry is tried on the provider. */
    data object Checking : SourceProgress

    /** The list is imported, [channels] so far. */
    data class Importing(val channels: Int) : SourceProgress
}

sealed interface SourceFailure {
    class Failed(val cause: Exception) : SourceFailure

    /** The list held nothing to keep; [skipped] channels were too long. */
    data class NoChannel(val skipped: Int) : SourceFailure
}

/** Why the app's data did not open. */
enum class DataFailure {
    STORAGE_FULL,

    /** The database cannot be read. It is left as it is until the user agrees to set it aside ([SourceFlow.startOver]). */
    DAMAGED,

    /** The damaged database is still in place: it could not be set aside. */
    NOT_SET_ASIDE,

    /** Found damaged once opened: the next process checks it before anything uses it. */
    DAMAGED_IN_USE,

    /** A newer version of the app was here: the data is whole, and this one is to be updated. */
    NEWER,

    OTHER;

    /** Whether opening it again may do better. */
    val canRetry: Boolean get() = this != NEWER

    val canStartOver: Boolean get() = this == DAMAGED || this == NOT_SET_ASIDE
}

/** Where the app stands with its sources: which screen is shown. */
sealed interface SourceState {
    /** The database is being read: nothing to show yet. */
    data object Opening : SourceState

    /** The app's data did not open; [SourceFlow.retry] opens it again. */
    data class Unavailable(val reason: DataFailure, val retrying: Boolean = false) : SourceState

    /** The form, with the [saved] sources next to it. [memoryOnly]: this device cannot keep secrets. */
    class Editing(
        val form: SourceForm,
        val saved: List<SavedSource> = emptyList(),
        val memoryOnly: Boolean = false,
        val progress: SourceProgress? = null,
        val failure: SourceFailure? = null,
    ) : SourceState

    /** The channels are there to watch, [source] being the one that was opened; [skipped] were left out by its import that just ended. */
    class Watching(
        val source: SavedSource,
        val playbacks: SourcePlaybacks,
        val skipped: Int,
    ) : SourceState
}

/** What [SourceFlow] works on, opened with the database. */
class SourceParts(
    val registry: SourceRegistry,
    val setup: SourceSetup,
    val importer: SourceImporter,
    val channels: ChannelStore,
    val movies: MovieStore,
    val series: SeriesStore,
    val readers: SourceReaders,
    val memoryOnly: Boolean,
)

/**
 * Adds, completes and opens the sources, one step at a time, in a [scope] that outlives the screens: an
 * import goes on when its screen leaves. One per process; its functions are called from the main
 * thread and do nothing while a step runs, [cancel] aside. Data that does not open ([parts] fails) is tried
 * again by [retry] alone, as often as the user wants; [failureOf] tells why it failed; [setAside] puts a damaged database away, then opens an empty one.
 * [addGuides] adds the guides the sources announce and imports those that are due, the one shown first: called beside the steps each time a
 * source shows, which waits for none of it. [onChanged] is told of a source whose account, address or settings changed, or that is gone:
 * whoever keeps it open for what plays reads it again. [refreshed] runs what is asked of the provider of a source kept already.
 * What another device does of the sources ([arrived], [deleted]) may be told from any thread: it is looked at on [main], where the viewer acts.
 * [closed] waits until no stream is open: a source is not asked for beside the one the player that was left still closes.
 * Nothing is logged here: an entry is all secrets; the [journal] knows the entry being tried as secret.
 */
class SourceFlow(
    private val scope: CoroutineScope,
    private val failureOf: (Exception) -> DataFailure,
    private val setAside: suspend () -> Unit = {},
    private val addGuides: suspend (String) -> Unit = {},
    private val journal: Journal? = null,
    private val onChanged: suspend (String) -> Unit = {},
    private val refreshed: suspend (id: String, download: suspend () -> Unit) -> Unit = { _, download -> download() },
    private val closed: suspend () -> Unit = {},
    private val main: CoroutineContext = EmptyCoroutineContext,
    private val parts: suspend () -> SourceParts,
) {
    private val current = MutableStateFlow<SourceState>(SourceState.Opening)
    val state: StateFlow<SourceState> = current.asStateFlow()

    @Volatile
    private var job: Job? = null

    /** The source shown last, until [addGuides] is called for it. */
    private val shown = Channel<String>(Channel.CONFLATED)

    init {
        // In the scope, not in a step: neither its cancel nor another step stops it. One call at a time; those asked
        // for meanwhile make one, after it.
        scope.launch {
            for (id in shown) {
                try {
                    addGuides(id)
                } catch (_: Exception) {
                    // The sources and their channels do without, until the next call. Only the end of the scope ends this.
                    ensureActive()
                }
            }
        }
    }

    /** Runs the last step anew, from the state given and after what is to come before the data opens. */
    private var again: (SourceState, suspend () -> Unit) -> Unit = { _, _ -> }
    private var started = false
    private var launchAddress = ""

    /** The source whose channels were shown last. */
    @Volatile
    private var watched: String? = null

    /** The screen that manages the sources is open over the form: nothing takes its place. Set on the main thread. */
    @Volatile
    var isManaging: Boolean = false

    /**
     * Called by each new activity. The first time, opens the first source, or asks the secrets of the first
     * one that lost them. A new [address] (debug launch extra) is imported as a list instead.
     */
    fun start(address: String) {
        if (address.isNotBlank() && address != launchAddress && (!started || !isBusy())) {
            launchAddress = address
            val form = SourceForm().apply { this[SourceField.LIST_URL].edit { replace(0, length, address) } }
            run(form, SourceState.Opening) {
                closed()
                importAdded(it.setup.addOrReuse(form.entry()))
            }
        } else if (!started) {
            run(SourceForm(), SourceState.Opening) { openFirst(it) }
        } else {
            // The process outlives the activities, for days on a box: a guide that did not arrive is asked for again here, its wait over.
            (current.value as? SourceState.Watching)?.let { shown.trySend(it.source.id) }
        }
        started = true
    }

    /** Tries the form shown, stores its source and imports it. A source that gives no channel is not kept. */
    fun submit() {
        val editing = current.value as? SourceState.Editing ?: return
        if (isBusy()) return
        val form = editing.form
        // Read here: the form is the main thread's.
        val entry = form.entry()
        val name = form.name()
        run(form, editing.with(SourceProgress.Checking)) { parts ->
            closed()
            val renewed = form.renewed
            // What is typed is no value of the vault yet: the journal masks it for as long as the entry is tried.
            tried(entry) {
                if (renewed == null) {
                    importAdded(AddedSource(parts.setup.add(entry, name), isNew = true))
                } else {
                    asking(renewed.id) {
                        var mayBeKept = true
                        try {
                            if (form.isMoved) parts.setup.move(renewed.id, entry) else parts.setup.renewSecrets(renewed.id, entry)
                        } catch (e: Exception) {
                            // Refused, it is as it was. Cancelled as it was kept, it is told of too: read again for nothing at worst.
                            mayBeKept = e is CancellationException
                            throw e
                        } finally {
                            if (mayBeKept) withContext(NonCancellable) { onChanged(renewed.id) }
                        }
                        importSource(renewed.id)
                    }
                }
            }
        }
    }

    /** Opens the saved source [id]. */
    fun open(id: String) {
        if (!isBusy()) run(newForm(), SourceState.Opening) { openSource(id) }
    }

    /** Shows an empty form, next to the saved sources. */
    fun edit() {
        if (!isBusy()) run(newForm(), SourceState.Opening) { idle() }
    }

    /** Asks the secrets of the saved source [id] again; the address of a list is one. */
    fun renew(id: String) {
        if (!isBusy()) run(SourceForm(), SourceState.Opening) { askSecrets(id) }
    }

    /** Asks for another server and another account for the saved source [id]. */
    fun move(id: String) {
        if (!isBusy()) run(SourceForm(), SourceState.Opening) { askSecrets(id, isMoved = true) }
    }

    /** Leaves the form of a saved source, for the channels it was opened from if it can; they may be those of the source that is asked about. */
    fun back() {
        val form = (current.value as? SourceState.Editing)?.form ?: return
        val from = watched
        if (from != null && (form.isMoved || form.renewed?.id != from)) open(from) else edit()
    }

    /** The source [id] is to be read again for what plays next. */
    suspend fun reopened(id: String) {
        (current.value as? SourceState.Watching)?.playbacks?.forget(id)
        onChanged(id)
    }

    /** What the provider of [id] told of its movies is to be asked for again. */
    suspend fun forgetMovieDetails(id: String) {
        (current.value as? SourceState.Watching)?.playbacks?.forgetMovieDetails(id)
    }

    /** The saved sources are not those the form shows beside it any more. */
    suspend fun savedChanged() {
        val shown = current.value as? SourceState.Editing ?: return
        if (shown.progress != null) return
        val saved = parts().saved()
        if (saved == shown.saved) return
        // Unless another step began meanwhile.
        current.compareAndSet(shown, SourceState.Editing(shown.form, saved, shown.memoryOnly, failure = shown.failure))
    }

    private suspend fun SourceParts.saved() = registry.all().map { SavedSource(it.id, it.name, importer.asideOf(it)) }

    /**
     * The list of source [id], which another device of the household added, is here: it opens in the place of an empty form that nobody is at, the app
     * having had nothing to show. Nothing that is watched, typed or chosen is left for it: it waits beside the form then.
     */
    suspend fun arrived(id: String) {
        val isTaken = withContext(main) {
            val now = current.value
            when {
                // Its guides are new as well.
                now is SourceState.Watching -> shown.trySend(id).isSuccess
                now is SourceState.Editing && now.isWaited() && !isManaging && watched == null -> true.also { open(id) }
                else -> false
            }
        }
        if (!isTaken) savedChanged()
    }

    /** The screen that covered a blank form is left: what came of the sources meanwhile opens as at a launch, where nothing was shown yet. */
    suspend fun uncovered() {
        savedChanged()
        withContext(main) {
            val now = current.value
            val isBlank = now is SourceState.Editing && now.progress == null && now.form.renewed == null && now.form.isBlank && now.saved.any { it.aside == null }
            if (isBlank && watched == null) run(newForm(), SourceState.Opening) { openFirst(it) }
        }
    }

    private fun SourceState.Editing.isWaited() = progress == null && failure == null && form.renewed == null && form.isBlank && !form.isInUse

    /** The source [id] is gone for good: the screens go to the first one left, or to the form, if it was the one they were opened on. */
    suspend fun deleted(id: String) {
        if (watched == id) watched = null
        // Another source may be the one in use, and the list hold channels of both.
        reopened(id)
        val isLeft = withContext(main) {
            val shown = current.value
            when {
                shown is SourceState.Watching && shown.source.id == id -> true.also { run(newForm(), SourceState.Opening) { openFirst(it) } }
                shown is SourceState.Editing && shown.progress == null && shown.form.renewed?.id == id -> true.also { edit() }
                else -> false
            }
        }
        if (!isLeft) savedChanged()
    }

    /** As [deleted], source [into] having all that was given to [id]: the screens go to that one. */
    suspend fun merged(id: String, into: String) {
        reopened(id)
        // Decided and done at once, on the thread of the screens: what they were opened on may change meanwhile.
        val isOpened = withContext(main) { ((current.value as? SourceState.Watching)?.source?.id == id).also { if (it) open(into) } }
        if (!isOpened) deleted(id)
    }

    /** Stops the running step; a source being added is forgotten, the form stays. */
    fun cancel() {
        job?.cancel()
    }

    /** Opens the data again, then takes up the step that could not run without it. */
    fun retry() {
        val shown = current.value as? SourceState.Unavailable ?: return
        if (!shown.retrying && shown.reason.canRetry) again(shown.copy(retrying = true)) {}
    }

    /** Sets the damaged database aside, the user having agreed, then goes on as [retry] does, on an empty one. */
    fun startOver() {
        val shown = current.value as? SourceState.Unavailable ?: return
        if (!shown.retrying && shown.reason.canStartOver) again(shown.copy(retrying = true), setAside)
    }

    private fun isBusy(): Boolean = when (val now = current.value) {
        SourceState.Opening -> true
        is SourceState.Unavailable -> now.retrying
        is SourceState.Editing -> now.progress != null
        is SourceState.Watching -> false
    }

    private suspend fun <T> tried(entry: SourceEntry, step: suspend () -> T): T = journal?.trying(entry.typedSecrets(), step) ?: step()

    // Atomic: cancelled before it starts, the step still gives the form back, or the flow would stay busy for good.
    @OptIn(DelicateCoroutinesApi::class)
    private fun run(form: SourceForm, first: SourceState, before: suspend () -> Unit = {}, step: suspend Step.(SourceParts) -> SourceState) {
        again = { state, beforeOpening -> run(form, state, beforeOpening, step) }
        current.value = first
        job = scope.launch(start = CoroutineStart.ATOMIC) {
            val running = Step(form)
            val end = try {
                before()
                running.step(running.open())
            } catch (e: CancellationException) {
                withContext(NonCancellable) { current.value = running.idle() }
                throw e
            } catch (e: Exception) {
                // A cancel that comes now must not stop the failure from ending the step.
                withContext(NonCancellable) { running.failed(e) }
            }
            current.value = end
            if (end is SourceState.Watching) {
                watched = end.source.id
                shown.trySend(end.source.id)
            }
        }
    }

    /** One step, started from [form]. */
    private inner class Step(private val form: SourceForm) {
        private var opened: SourceParts? = null

        suspend fun open(): SourceParts = parts().also { opened = it }

        private fun opened() = checkNotNull(opened)

        /** Without the data no form is of any use: nothing could be stored. */
        suspend fun failed(e: Exception): SourceState =
            if (opened == null) SourceState.Unavailable(failureOf(e)) else idle(SourceFailure.Failed(e))

        /** The form, waiting for the user; without the saved sources when cancelled before the data opened. */
        suspend fun idle(failure: SourceFailure? = null, shown: SourceForm = form): SourceState.Editing {
            val parts = opened ?: return SourceState.Editing(shown, failure = failure)
            val saved = try {
                parts.saved()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            return SourceState.Editing(shown, saved, parts.memoryOnly, failure = failure)
        }

        /** Runs [step], which asks the provider of source [id], as [refreshed] has it done; its result. */
        suspend fun asking(id: String, step: suspend () -> SourceState): SourceState {
            var end: SourceState? = null
            refreshed(id) { end = step() }
            return checkNotNull(end)
        }

        /** Imports a source just added; unless it was there before, it is kept only with its channels, whatever but a cancel comes past their import. */
        suspend fun importAdded(added: AddedSource): SourceState {
            var imported = false
            val end = try {
                asking(added.id) { importSource(added.id) { imported = true } }
            } catch (e: CancellationException) {
                imported = false
                throw e
            } catch (e: Exception) {
                if (!imported) throw e
                // An empty form: the entry sent again would add the source, now saved, a second time.
                return withContext(NonCancellable) { idle(SourceFailure.Failed(e), newForm()) }
            } finally {
                if (added.isNew && !imported) withContext(NonCancellable) { opened().registry.discard(added.id) }
            }
            // Read again: the saved sources no longer hold this one.
            return if (end is SourceState.Editing) idle(end.failure, end.form) else end
        }

        /**
         * The first source that lost its secrets, to ask for them, else the first one. Those that another device added and that are not for a launch to ask for are
         * left beside the form with the reason, for the viewer to choose or for their turn to come: they have no list here that can be read.
         */
        suspend fun openFirst(parts: SourceParts): SourceState {
            val sources = parts.registry.all().filter { parts.importer.asideOf(it) == null }
            val locked = sources.firstOrNull { parts.registry.open(it.id)?.secrets == null }
            return (locked ?: sources.firstOrNull())?.let { openSource(it.id) } ?: idle(shown = newForm())
        }

        /** The channels of source [id]. Without a readable one (an import cut short, a new key), they are imported, once. */
        suspend fun openSource(id: String): SourceState {
            val source = opened().registry.open(id) ?: return idle(shown = newForm())
            if (source.secrets == null) return askSecrets(id)
            if (opened().channels.isReadable(id) && opened().channels.count(id) > 0) return watch(id, skipped = 0)
            // Said, and cancellable: the provider may take long to answer.
            current.value = idle().with(SourceProgress.Checking)
            return asking(id) {
                importSource(id, first = { opened().registry.open(id)?.let { opened().setup.checkAccount(it) } }, begins = SourceProgress.Checking)
            }
        }

        suspend fun askSecrets(id: String, isMoved: Boolean = false): SourceState {
            val source = opened().registry.open(id)?.source ?: return idle(shown = newForm())
            return idle(shown = newForm(source.type, SavedSource(id, source.name), isMoved))
        }

        /**
         * Imports source [id], what is to be asked of its provider [first] being so beside no other import of it, then shows it; [onImported] is called in between,
         * once its channels are stored. The form says that it [begins] until its list is awaited.
         */
        suspend fun importSource(id: String, first: suspend () -> Unit = {}, begins: SourceProgress = SourceProgress.Importing(0), onImported: () -> Unit = {}): SourceState {
            val waiting = idle()
            current.value = waiting.with(begins)
            closed()
            val result = coroutineScope {
                val count = launch {
                    opened().importer.progress.mapNotNull { it[id] }.collect { current.value = waiting.with(SourceProgress.Importing(it)) }
                }
                try {
                    opened().importer.import(id, first)
                } finally {
                    count.cancel()
                }
            }
            return when (result) {
                is ImportResult.Imported -> {
                    onImported()
                    watch(id, result.skipped)
                }
                // The list in place is there to be watched.
                ImportResult.Unchanged, is ImportResult.Shrunk -> {
                    onImported()
                    watch(id, skipped = 0)
                }
                is ImportResult.Empty -> idle(SourceFailure.NoChannel(result.skipped))
                ImportResult.MissingSecrets -> askSecrets(id)
                ImportResult.Superseded -> idle(shown = newForm())
            }
        }

        private fun Source.offset() = offset_minutes.minutes

        private suspend fun watch(id: String, skipped: Int): SourceState {
            val parts = opened()
            val opened = parts.registry.open(id) ?: return idle(shown = newForm())
            val secrets = opened.secrets ?: return askSecrets(id)
            return SourceState.Watching(
                source = SavedSource(id, opened.source.name),
                playbacks = SourcePlaybacks(id, SourcePlayback(id, opened.source.offset(), parts.readers.of(opened.source), secrets, parts.channels, parts.movies, parts.series, opened.source.address())) { other ->
                    parts.registry.open(other)?.let { found ->
                        found.secrets?.let { SourcePlayback(other, found.source.offset(), parts.readers.of(found.source), it, parts.channels, parts.movies, parts.series, found.source.address()) }
                    }
                },
                skipped = skipped,
            )
        }
    }

    /**
     * A form made by a step, off the main thread. In a snapshot of its own: Compose refuses to read a state born
     * in the global one after the composition began, which a new activity's first one may have.
     */
    private fun newForm(type: SourceType = SourceType.M3U, renewed: SavedSource? = null, isMoved: Boolean = false): SourceForm =
        Snapshot.withMutableSnapshot { SourceForm(type, renewed, isMoved) }

    private fun SourceState.Editing.with(progress: SourceProgress) = SourceState.Editing(form, saved, memoryOnly, progress)
}
