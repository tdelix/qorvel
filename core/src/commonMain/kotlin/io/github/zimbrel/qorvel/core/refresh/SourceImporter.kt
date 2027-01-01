package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.db.ChannelLimits
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.ListSwap
import io.github.zimbrel.qorvel.core.db.OpenedSource
import io.github.zimbrel.qorvel.core.db.ReplayedList
import io.github.zimbrel.qorvel.core.db.Source
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.StoredLine
import io.github.zimbrel.qorvel.core.db.storable
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.net.Online
import io.github.zimbrel.qorvel.core.net.Validators
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SourceReader
import io.github.zimbrel.qorvel.core.sources.SourceReaders
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.m3u.M3uAnswer
import io.github.zimbrel.qorvel.core.sources.m3u.M3uReader
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamException
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamReader
import io.github.zimbrel.qorvel.core.sync.SourceDeposits
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** How an import that did not fail ended. */
sealed interface ImportResult {
    /** The cache holds the list: [channels] stored, [skipped] left out for their size. */
    data class Imported(val channels: Int, val skipped: Int) : ImportResult

    /** The server said the list did not change: the cache stays as it is. */
    data object Unchanged : ImportResult

    /** The list gave no channel to store: the previous cache stays. */
    data class Empty(val skipped: Int) : ImportResult

    /**
     * The list gave [channels] only, far fewer than the one in place: most likely the provider or the account is in trouble. The
     * previous cache stays, unless it lasts.
     */
    data class Shrunk(val channels: Int) : ImportResult

    /** The vault misses a secret of the source, or another device gave it an address that could not have been typed here: to be asked again. Nothing was requested. */
    data object MissingSecrets : ImportResult

    /** The source does not exist, or was deleted or given another address or other secrets meanwhile. Nothing was stored. */
    data object Superseded : ImportResult
}

/**
 * Imports the channels of a source into its cache: reads its list, stages it by batches, then writes what differs from the
 * cache in one transaction ([ChannelStore]). The decoration lines of a list are left out, and give the channels without group
 * that follow them a group of their own ([Sections]). A failure or a cancellation leaves the previous cache.
 * The account of an Xtream source is asked too, for its limit of connections and its stream format; without an answer,
 * those known stay. Once the list is in place, its channels are matched to their guides again unless they are the same, and the
 * guides it announced take the addresses it now gives; a failure of either does not make the import fail.
 *
 * An M3U list already in the cache is asked for only if it changed, unless it is old ([WHOLE_EVERY]). The other types answer by
 * several requests to an API, which no single validator describes.
 *
 * Failures of the reader go to the caller as they are: `NetException`, `M3uException`, `XtreamException`,
 * `StalkerException`, whose messages carry no credential. Each import runs in its caller's coroutine, on
 * [ioContext]; those of one source run one after the other.
 *
 * One instance per process, on the one [registry] that changes the sources: it alone knows whether an
 * import runs, hence when the lists left in the folder of [readers] by a killed process may be deleted.
 *
 * @param failures those of the refreshes that give nothing, for [importIfDue] not to ask again too soon.
 * @param appVersion another one may read the same list otherwise: each is then downloaded whole once.
 * @param deposits what is known of the sources that another device added; null as long as none can come.
 * @param onUnmatched told why the channels of a list in place could not be matched to their guides; [matchLeft] tries again.
 */
class SourceImporter(
    private val registry: SourceRegistry,
    private val store: ChannelStore,
    private val matches: EpgMatchStore,
    private val announced: AnnouncedGuides,
    private val readers: SourceReaders,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
    private val appVersion: String,
    private val failures: SourceFailures = SourceFailures(),
    internal val deposits: SourceDeposits? = null,
    private val onUnmatched: (Exception) -> Unit = {},
) {
    private val channelsRead = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** The running imports, by source: the channels stored so far, 0 while the list is awaited. */
    val progress: StateFlow<Map<String, Int>> = channelsRead.asStateFlow()

    /** Guards [running] and [sourceLocks]; held while orphans are deleted, so that no import starts meanwhile. */
    private val gate = Mutex()
    private var running = 0
    private val sourceLocks = mutableMapOf<String, Mutex>()

    /** Deletes what killed processes left of their lists, files and staged channels, unless an import runs; called once at startup. */
    suspend fun purgeOrphans() = gate.withLock {
        purgeWhenIdle()
        if (running == 0) quietly { store.clearImports() }
    }

    /**
     * Reads again, at startup and without any request, the lists stored by an older version of the rules of [Sections]: their
     * separators go, their channels take their sections, as an import would give them. Once: the next start finds them read. A
     * failure leaves them to the next start, or to their next import.
     */
    suspend fun replayStoredLists() {
        gate.withLock { quietly { store.replayLists(READING_RULES, clock.now(), ::replayed) } }
    }

    /**
     * Matches to their guides the channels of the lists that were put in place and not matched since, by an app that was killed or a match that failed: they
     * would show no programme until the next import. Without any request; to be called once the app has shown itself, then again as it comes back.
     */
    suspend fun matchLeft() = registry.all().filter { it.last_refreshed_at != null && it.last_checked_at == null }
        .forEach { source -> alone(source.id) { matching { matches.matchLeft(source.id) } } }

    /** [quietly], but for what [onUnmatched] is told. */
    private suspend fun matching(step: suspend () -> Unit): Boolean = quietly {
        try {
            step()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onUnmatched(e)
            throw e
        }
    }

    /**
     * Imports source [sourceId], after its running import if there is one; [ImportResult.Unchanged], and nothing asked, when that one was the first to put its list in
     * place. All that is asked of its provider is so within [online], which
     * ends before the list is put in place. What is to be asked of it [first] is so beside no import of the source; what it throws ends this one, which is no failure of
     * the list then.
     */
    suspend fun import(sourceId: String, first: suspend () -> Unit = {}, online: Online = { it() }): ImportResult {
        val hadNoList = hasNoList(sourceId)
        return alone(sourceId) {
            if (hadNoList && !hasNoList(sourceId)) return@alone ImportResult.Unchanged
            first()
            importNow(sourceId, online)
        }
    }

    /** Whether no list of source [sourceId] as it is now was ever put in place. */
    private suspend fun hasNoList(sourceId: String) = registry.open(sourceId)?.source?.last_refreshed_at == null

    /** Whether source [sourceId] can be watched: its channels are here, and what opens them. */
    internal suspend fun isHeld(sourceId: String): Boolean = registry.open(sourceId)?.secrets != null && store.isReadable(sourceId) && store.count(sourceId) > 0

    /**
     * Imports [sourceId] again when its cache no longer decrypts
     * ([Unreadable][io.github.zimbrel.qorvel.core.db.CacheRead.Unreadable]); null when it reads.
     */
    suspend fun importIfUnreadable(sourceId: String): ImportResult? =
        alone(sourceId) { if (store.isReadable(sourceId)) null else importNow(sourceId) }

    /**
     * The scheduled refresh of [sourceId]: imports it if its interval has passed, and the wait of its last failure, null otherwise. After its
     * running import if there is one, which may leave nothing to do. All that is asked of its provider is so within [online], as in [import]. A source that
     * another device added, and that a television of the household is still to read for all, is left to [importFirst]: the day it was added says nothing of
     * whose turn it is.
     */
    suspend fun importIfDue(sourceId: String, online: Online = { it() }): ImportResult? = alone(sourceId) {
        val source = registry.open(sourceId)?.source
        when {
            source?.refreshPlan(failures.all.value[sourceId])?.isDue(clock.now()) == false -> null
            source != null && deposits?.awaitsItsTurn(source) == true -> null
            else -> importNow(sourceId, online)
        }
    }

    /**
     * The first import of [sourceId], which another device added: null when its list was read already, or when it gave nothing and is to be left alone for
     * now. Once the app was started again without what [SourceFailures.takeUp] goes on from, what its provider refused waits from the day it was added, as in
     * [importIfDue]: nothing tells how long ago that was.
     */
    internal suspend fun importFirst(sourceId: String): ImportResult? = alone(sourceId) {
        val due = registry.open(sourceId)?.source?.firstDueAt()
        if (due == null || due > clock.now()) null else importNow(sourceId)
    }

    /** From when on [importFirst] asks for [sourceId], maybe already; null once its list was read, or without such a source. */
    internal suspend fun firstDueAt(sourceId: String): Instant? = registry.open(sourceId)?.source?.firstDueAt()

    private fun Source.firstDueAt(): Instant? {
        val now = clock.now()
        val failed = failures.all.value[id]
        return when {
            last_refreshed_at != null -> null
            // Never asked for as it is now: the failures of before were of another address, or of another file.
            failure == null && shrunk_to == null -> now
            failed == null -> if (failure == RefreshFailure.UNREACHABLE) now else refreshPlan(failed = null).dueAt(now)
            // Nobody imported it on a screen: it does not wait from the day it was added.
            else -> RefreshPlan(id, refresh_interval_ms, refreshedAt = null, createdAt = null, failed.at.toEpochMilliseconds(), failed.count).dueAt(now)
        }
    }

    /**
     * Why a launch of the app leaves [source] alone rather than open it, null when it does not: another device added it, its list was not read here since, and it
     * waits, gave nothing or came with an address that is refused. The next launches would ask for it each time; the viewer may still, by choosing it.
     */
    suspend fun asideOf(source: Source): SetAside? {
        val deposits = deposits ?: return null
        val opened = registry.open(source.id) ?: return null
        return when {
            opened.isRefused || opened.secrets != null && deposits.isRefused(opened) -> SetAside.AddressRefused
            // To be typed again, as for any source.
            opened.secrets == null -> null
            else -> deposits.asideOf(opened.source)
        }
    }

    private suspend fun <T> alone(sourceId: String, block: suspend () -> T): T =
        gate.withLock { sourceLocks.getOrPut(sourceId) { Mutex() } }.withLock { block() }

    private suspend fun importNow(sourceId: String, online: Online = { it() }): ImportResult {
        gate.withLock {
            purgeWhenIdle()
            running++
        }
        try {
            return withContext(ioContext) { importOpened(sourceId, online) }
        } finally {
            channelsRead.update { it - sourceId }
            withContext(NonCancellable) { gate.withLock { running-- } }
        }
    }

    private suspend fun purgeWhenIdle() {
        if (running > 0) return
        withContext(ioContext) {
            try {
                readers.deleteOrphans()
            } catch (_: IOException) {
                // The next import tries again: a leftover file is no reason to refuse this one.
            }
        }
    }

    private suspend fun importOpened(sourceId: String, online: Online): ImportResult {
        store.readBy(appVersion, clock.now())
        val opened = registry.open(sourceId) ?: return ImportResult.Superseded
        val secrets = opened.secrets ?: return ImportResult.MissingSecrets
        // Whoever asked for the import: what this device would not have kept of something typed is to be typed again.
        if (deposits?.isRefused(opened) == true) return ImportResult.MissingSecrets
        channelsRead.update { it + (sourceId to 0) }
        store.beginImport(sourceId)
        try {
            val result = Run(opened, online).read(readers.of(opened.source), secrets)
            if (result is ImportResult.Empty || result is ImportResult.Shrunk) fail(sourceId, mayPass = false) else quietly { failures.forget(sourceId) }
            noteOutcome(opened, if (result is ImportResult.Empty) RefreshFailure.EMPTY else null, (result as? ImportResult.Shrunk)?.channels)
            return result
        } catch (_: SourceSuperseded) {
            return ImportResult.Superseded
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A download that is stopped may fail as a network that breaks, or as the app going behind another: it is no failure.
            currentCoroutineContext().ensureActive()
            if (e is NetException.Behind) throw e
            fail(sourceId, e.mayPassSoon())
            // The refusal of the list told it: nothing more is asked of the provider.
            if (e is XtreamException.AccountExpired) quietly { registry.noteExpiry(opened, e.expiresAt) }
            noteOutcome(opened, RefreshFailure.of(e))
            throw e
        } finally {
            withContext(NonCancellable) { clearStaged(sourceId) }
        }
    }

    /** A refusal that could not be kept for the next process holds for this one. */
    private suspend fun fail(sourceId: String, mayPass: Boolean) {
        quietly { failures.add(sourceId, clock.now(), mayPass) }
    }

    /** For the screen of the sources: nobody watches most refreshes. Without it, the import ended all the same. */
    private suspend fun noteOutcome(opened: OpenedSource, failure: RefreshFailure?, shrunkTo: Int? = null) {
        quietly { registry.noteOutcome(opened, failure, shrunkTo) }
    }

    /** Never hides the failure that ended the import: the next one clears the table first anyway. */
    private suspend fun clearStaged(sourceId: String) = quietly { store.clearImport(sourceId) }

    /** False when [step] failed. */
    private suspend fun quietly(step: suspend () -> Unit): Boolean {
        try {
            step()
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
    }

    /** Ends the reading of a list whose source changed. */
    private class SourceSuperseded : Exception()

    /** One import of [opened], its batch and its counts. */
    private inner class Run(private val opened: OpenedSource, private val online: Online) {
        private val sourceId = opened.source.id
        private val batch = ArrayList<IndexedValue<ReadChannel>>(BATCH)
        private var position = 0
        private var skipped = 0
        private var staged = 0
        private val sections = Sections()

        suspend fun read(reader: SourceReader, secrets: SourceSecrets): ImportResult {
            var answer: M3uAnswer? = null
            val groups = if (reader is M3uReader) {
                // Its groups come with the channels: categories() would download the list once more. A section takes the place
                // of its separator.
                val names = LinkedHashMap<String, String>()
                reader.channels(secrets, known(), online) { answer = it }.collect { channel ->
                    add(channel)?.groupKey?.let { key -> names.getOrPut(key) { sections.nameOf(key) ?: key } }
                }
                names.entries.mapIndexed { order, (key, name) -> ReadCategory(key = key, name = name, order = order) }
            } else {
                var categories = emptyList<ReadCategory>()
                online {
                    categories = reader.categories(secrets)
                    reader.channels(secrets).collect { channel -> add(channel) }
                    flush()
                    // Before the list is shown: its channels are asked for in the format of the account.
                    if (staged > 0 && reader is XtreamReader) quietly { registry.readAccount(opened, reader, secrets) }
                }
                // The categories have an order of their own, apart from the channels: the sections come after them.
                categories + sections.used().map { it.copy(order = categories.size + it.order) }
            }
            if (answer == M3uAnswer.Unchanged) return leaveUnchanged()
            val list = answer as? M3uAnswer.Whole
            flush()
            if (staged == 0) return unlessChanged { ImportResult.Empty(skipped) }
            val storableGroups = groups.mapNotNull { it.storable() }
            val sealedGuides = store.sealGuides(sourceId, list?.guideUrls.orEmpty().filter { it.length <= ChannelLimits.MAX_ADDRESS_LENGTH })
            val shown = matches.shownBy(sourceId)
            // Whatever becomes of the caller: nothing else would match the new channels before the next import.
            return withContext(NonCancellable) {
                when (val swap = unlessChanged { store.commitImport(sourceId, storableGroups, sealedGuides, clock.now()) }) {
                    is ListSwap.Refused -> ImportResult.Shrunk(swap.channels)
                    is ListSwap.Done -> {
                        // The list is in place: a failure here is made up for by [matchLeft], or by the next import, of the source or of a guide.
                        val isMatched = !swap.isToMatch || matching { matches.rematch(sourceId, shown) }
                        val isFollowed = quietly { announced.follow(sourceId) }
                        if (isMatched && isFollowed && list != null) quietly { unlessChanged { store.keepValidators(sourceId, list.validators) } }
                        ImportResult.Imported(swap.channels, skipped)
                    }
                }
            }
        }

        /** What to ask the list with: nothing when it is not in the cache, nor once in a while. */
        private suspend fun known(): Validators {
            val source = opened.source
            val age = source.last_refreshed_at?.let { clock.now() - Instant.fromEpochMilliseconds(it) }
            val isRecent = age != null && !age.isNegative() && age < WHOLE_EVERY
            return if (isRecent && store.holdsList(sourceId)) Validators(source.etag, source.last_modified) else Validators.NONE
        }

        /** The guides may follow all the same: which one an announcement names depends on the others too. */
        private suspend fun leaveUnchanged(): ImportResult = withContext(NonCancellable) {
            unlessChanged { store.noteUnchanged(sourceId, clock.now()) }
            quietly { announced.follow(sourceId) }
            ImportResult.Unchanged
        }

        /**
         * Batches [channel] under its position in the list, in its section; returns what is stored of it, null when skipped or a
         * separator, which is no channel: neither stored nor counted.
         */
        private suspend fun add(channel: ReadChannel): ReadChannel? {
            val placed = sections.place(channel) ?: return null
            val kept = placed.storable()
            if (kept == null) skipped++ else batch += IndexedValue(position, kept)
            position++
            if (batch.size == BATCH) flush()
            return kept
        }

        private suspend fun flush() {
            if (batch.isEmpty()) return
            val sealed = store.seal(sourceId, batch)
            unlessChanged { store.stage(sourceId, sealed) }
            staged += batch.size
            batch.clear()
            channelsRead.update { it + (sourceId to staged) }
        }

        private suspend fun <T : Any> unlessChanged(write: suspend () -> T): T =
            registry.ifUnchanged(opened, write) ?: throw SourceSuperseded()
    }

    companion object {
        /** The rules the lists are read by, apart from their files: other ones read the stored lists again ([replayStoredLists]). */
        private const val READING_RULES = "sections 2"

        /** Channels written in one transaction. */
        const val BATCH = 500

        /** A server that answers wrongly that its list did not change is believed for that long. */
        val WHOLE_EVERY = 7.days
    }
}

/**
 * What a list of [type] stored as [lines] with [groups] becomes by the rules of [Sections]. A channel already in the group of a section
 * takes its label. The groups are ordered as an import gives them: those of an M3U list by their first channel, those of the other
 * types in their order, then the sections.
 */
internal fun replayed(type: SourceType, lines: List<StoredLine>, groups: List<ReadCategory>): ReplayedList {
    val sections = Sections()
    val gone = ArrayList<String>()
    val moved = ArrayList<StoredLine>()
    val kept = ArrayList<StoredLine>(lines.size)
    lines.forEach { line ->
        val placed = sections.placeOf(line.name, line.tvgId, line.groupKey)
        if (placed == null) {
            gone += line.key
            return@forEach
        }
        val section = placed.section ?: placed.groupKey?.takeIf { it.startsWith(SeparatorLines.SECTION) }?.removePrefix(SeparatorLines.SECTION)
        val now = line.copy(groupKey = placed.groupKey, section = section)
        if (now != line) moved += now
        kept += now
    }
    val stored = groups.associateBy { it.key }
    val inPlace = if (type == SourceType.M3U) {
        kept.mapNotNullTo(LinkedHashSet()) { it.groupKey }.mapIndexed { order, key ->
            stored[key]?.copy(order = order) ?: ReadCategory(key, sections.nameOf(key) ?: key, order)
        }
    } else {
        val after = (groups.maxOfOrNull { it.order } ?: -1) + 1
        groups + sections.used().filter { it.key !in stored }.mapIndexed { index, section -> section.copy(order = after + index) }
    }
    return ReplayedList(gone, moved, inPlace)
}
