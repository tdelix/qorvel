package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.Guide
import io.github.zimbrel.qorvel.core.db.GuideContentStore
import io.github.zimbrel.qorvel.core.db.GuideImport
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.GuideSwap
import io.github.zimbrel.qorvel.core.db.KeptWindow
import io.github.zimbrel.qorvel.core.db.StagedProgramme
import io.github.zimbrel.qorvel.core.epg.KeptLanguages
import io.github.zimbrel.qorvel.core.epg.StoredGuideChannel
import io.github.zimbrel.qorvel.core.epg.storable
import io.github.zimbrel.qorvel.core.net.Fetched
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.net.Online
import io.github.zimbrel.qorvel.core.net.Validators
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.sources.m3u.M3uReader
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvChannel
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvException
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvProgramme
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvReadSummary
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvReader
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/** How an import of a guide that did not fail ended. */
sealed interface GuideImportResult {
    /** The guide is in place: [programmes] kept of its [channels], [skipped] elements unreadable or too long. */
    data class Imported(val channels: Int, val programmes: Int, val skipped: Int) : GuideImportResult

    /** The server said the guide did not change: its content stays as it is. */
    data object Unchanged : GuideImportResult

    /** The file held no channel, or no programme at all: the previous content stays. */
    data object Empty : GuideImportResult

    /** The vault no longer decrypts the address of the guide: it is to be asked again. Nothing was requested. */
    data object MissingAddress : GuideImportResult

    /** The guide does not exist, or was deleted or given another address meanwhile. Nothing was stored. */
    data object Superseded : GuideImportResult
}

/**
 * Imports the content of a guide: its channels, then the programmes of those its sources are matched to,
 * from the replay depth of their channels to [DAYS_AHEAD] days in the times shown, in the languages of the profiles. The sources
 * are matched again with it.
 *
 * Each import first purges every guide of what is over, beyond the replay depth of its channels.
 *
 * All is written beside the previous content, which a failure or a cancellation leaves as it was, with its
 * matches ([GuideContentStore]). A guide that gives channels after programmes is read a second time when they
 * change what is to be kept.
 *
 * A guide in place is asked for only if it changed, as long as the same file would give the same content: the version of
 * the app, the languages, the offsets and the matches are those it was read with, and it had nothing after the last day
 * kept, which another day brings within the window.
 *
 * Failures of the reader go to the caller as they are: `NetException`, [XmltvException]; none quotes the address. They
 * are counted with the guide, as is one that gives nothing: each makes the next scheduled import wait longer.
 *
 * One instance per process, which runs one import at a time: it alone knows that what no guide owns is of no use.
 *
 * @param deviceLanguages the languages of the device, for the profiles that follow it.
 * @param freeSpace usable bytes where the database is.
 * @param appVersion another one may read the same guide otherwise.
 */
class GuideImporter(
    private val guides: GuideStore,
    private val content: GuideContentStore,
    private val matches: EpgMatchStore,
    private val profiles: ProfileStore,
    private val reader: XmltvReader,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
    private val deviceLanguages: () -> List<String>,
    private val freeSpace: () -> Long,
    private val appVersion: String,
) {
    private val alone = Mutex()

    private val downloading = MutableStateFlow<String?>(null)

    /**
     * The guide that is being imported, null when none is: set under the lock when its import begins, cleared when it ends, however it
     * ends. A request of the user for that same guide has nothing to add to it.
     */
    val downloadingNow: StateFlow<String?> = downloading.asStateFlow()

    /**
     * Deletes what cancelled imports and killed processes left, and the programmes that are over, then indexes the titles of those that a former
     * version kept; called once at startup.
     */
    suspend fun purgeOrphans() = alone.withLock {
        content.purgeOrphans()
        purgeOver()
        // The search alone wants them: no import is to fail for it.
        quietly { content.indexFormerTitles() }
    }

    /** Whatever becomes of the import it comes before: a guide that fails, or that nothing imports any more, shrinks all the same. */
    private suspend fun purgeOver() = quietly { content.purgeOver(clock.now(), matches::keptOf) }

    /**
     * Imports guide [guideId], after the running import if there is one. It is downloaded within [online], which ends before it is put in
     * place, and is called again for a guide that is to be read a second time.
     */
    suspend fun import(guideId: String, online: Online = { it() }): GuideImportResult =
        alone.withLock { importNow(guideId, mayBeRefusedForNow = { false }, online) }

    private suspend fun importNow(guideId: String, mayBeRefusedForNow: () -> Boolean, online: Online = { it() }): GuideImportResult {
        downloading.value = guideId
        try {
            return importNowHeld(guideId, mayBeRefusedForNow, online)
        } finally {
            downloading.value = null
        }
    }

    private suspend fun importNowHeld(guideId: String, mayBeRefusedForNow: () -> Boolean, online: Online): GuideImportResult {
        content.purgeOrphans()
        purgeOver()
        return try {
            importOpened(guideId, mayBeRefusedForNow, online).also { purgeQuietly() }
        } catch (_: GuideSuperseded) {
            purgeQuietly()
            GuideImportResult.Superseded
        } catch (e: CancellationException) {
            // The caller is not kept waiting: nothing shows, and the next import or the next start deletes it.
            throw e
        } catch (e: Exception) {
            purgeQuietly()
            throw e
        }
    }

    /**
     * The scheduled import of [guideId]: null, and nothing asked, unless a source uses it and it is due. After the
     * running import if there is one, which may leave nothing to do.
     *
     * @param mayBeRefusedForNow asked when the server refuses the guide: whether something else holds a connection of the account,
     * which may allow one alone. The refusal is then a failure as any other, tried again soon.
     * @param online as that of [import].
     */
    suspend fun importIfDue(guideId: String, mayBeRefusedForNow: () -> Boolean = { false }, online: Online = { it() }): GuideImportResult? = alone.withLock {
        val plan = guides.plans().firstOrNull { it.id == guideId }
        if (plan?.isDue(clock.now()) == true) importNow(guideId, mayBeRefusedForNow, online) else null
    }

    /** Never hides how the import ended, a guide put in place or a failure: the next one purges first anyway. */
    private suspend fun purgeQuietly() = quietly { content.purgeOrphans() }

    private suspend fun quietly(clean: suspend () -> Unit) {
        try {
            clean()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
    }

    /**
     * To be called once a profile has another language: the guides in place that were read without it are taken again at once, as
     * nothing of it was kept. What they show stays until then. It waits for the import that runs, which may have begun without it.
     */
    suspend fun followLanguages() = alone.withLock {
        val languages = withContext(ioContext) { profiles.languages(deviceLanguages()) }
        content.expireUnlessReadBy { hadKept(it, languages) }
    }

    /** Whether a guide read by [rules] kept the texts in [languages]. */
    private fun hadKept(rules: String, languages: Set<String>): Boolean {
        val kept = KeptLanguages(rules.substringAfterLast(BEFORE_LANGUAGES).split(',').toSet())
        return languages.all { it in kept }
    }

    private suspend fun importOpened(guideId: String, mayBeRefusedForNow: () -> Boolean, online: Online, whole: Boolean = false): GuideImportResult {
        val languages = withContext(ioContext) { profiles.languages(deviceLanguages()) }
        content.readBy("$appVersion$BEFORE_LANGUAGES${languages.sorted().joinToString(",")}", clock.now()) { hadKept(it, languages) }
        val opened = guides.open(guideId) ?: return GuideImportResult.Superseded
        val url = opened.guide.url ?: return GuideImportResult.MissingAddress
        val staged = GuideImport(guideId, opened.addressCipher, opened.guide.offsetMinutes)
        val known = if (whole) Validators.NONE else known(opened.guide)
        try {
            val result = Run(staged, url, known, KeptLanguages(languages), online).import()
            if (result == GuideImportResult.Unchanged) {
                val holds = content.noteUnchanged(staged, known, clock.now()) ?: throw GuideSuperseded()
                // Something is missing in it since it was asked for.
                return if (holds) result else importOpened(guideId, mayBeRefusedForNow, online, whole = true)
            }
            if (result == GuideImportResult.Empty) quietly { content.fail(staged, clock.now(), RefreshFailure.EMPTY, hopeless = false) }
            return result
        } catch (e: GuideSuperseded) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A download that is stopped may fail as a network that breaks, or as the app going behind another: it is no failure.
            currentCoroutineContext().ensureActive()
            if (e is NetException.Behind) throw e
            val hopeless = e.isHopeless() && !(e is NetException.HttpStatus && mayBeRefusedForNow())
            quietly { content.fail(staged, clock.now(), RefreshFailure.of(e), hopeless) }
            throw e
        }
    }

    /** What to ask [guide] with: nothing when its content ran out, was never there, was dated by a clock ahead of time, or may lack what a list shows. */
    private suspend fun known(guide: Guide): Validators {
        val now = clock.now()
        val isPast = guide.lastRefreshedAt != null && guide.lastRefreshedAt <= now.toEpochMilliseconds()
        val isWhole = isPast && content.lastsAfter(guide.id, now) && matches.areMatched(guide.id)
        return if (isWhole) Validators(guide.etag, guide.lastModified) else Validators.NONE
    }

    /** What another try soon would not change: a refusal, for which the account may be blocked, or a full storage. */
    private fun Exception.isHopeless() = this is XmltvException.NoSpace || (this is NetException.HttpStatus && code < SERVER_ERROR)

    /** Ends the reading of a guide that changed. */
    private class GuideSuperseded : Exception()

    /** Where the programmes of a kept channel go: those that end after [from] and start before [to]. */
    private class Slot(val channelId: Long, val from: Long, val to: Long)

    /** One import, its batches and its counts. */
    private inner class Run(
        private val staged: GuideImport,
        private val url: String,
        private val known: Validators,
        private val languages: KeptLanguages,
        private val online: Online,
    ) {
        /** The time of the guide that shows as now, the offsets of the sources aside ([KeptWindow]). */
        private val now = clock.now() - staged.offsetMinutes.minutes

        private val channelBatch = ArrayList<StoredGuideChannel>(BATCH)
        private val programmeBatch = ArrayList<StagedProgramme>(BATCH)

        /** Null until the first programme. */
        private var wanted: Map<String, KeptWindow>? = null
        private var slots = emptyMap<String, Slot>()
        private var channels = 0
        private var programmes = 0
        private var tooLong = 0

        /** A programme starts after all that is kept: the same file gives more another day. */
        private var goesFurther = false

        suspend fun import(): GuideImportResult {
            checkSpace()
            val read = download { reader.read(url, ::addChannel, ::addProgramme, known) } ?: return GuideImportResult.Unchanged
            val summary = read.value
            var validators = read.validators
            flushChannels()
            flushProgrammes()
            if (channels == 0 || summary.programmes == 0) return GuideImportResult.Empty

            var swap = putInPlace(anyway = false, validators)
            if (swap is GuideSwap.Incomplete) {
                content.deleteProgrammes(slots.values.map { it.channelId })
                programmes = 0
                want(swap.wanted)
                val again = download { reader.read(url, onChannel = {}, onProgramme = ::addProgramme) }
                if (again == null || again.value.programmes == 0) return GuideImportResult.Empty
                flushProgrammes()
                // Its channels come from one answer, its programmes from the other.
                if (again.validators != validators) validators = Validators.NONE
                // Once: a source that changed again waits for the next import.
                swap = putInPlace(anyway = true, validators)
            }
            if (swap !is GuideSwap.Done) throw GuideSuperseded()
            // A channel that came late may have undone a match. The guide is in place: what stays of it goes with the next import.
            val undone = slots.filterKeys { it !in swap.wanted }.values.map { it.channelId }
            quietly { programmes -= content.deleteProgrammes(undone) }
            return GuideImportResult.Imported(channels, programmes, summary.skipped + tooLong)
        }

        private suspend fun download(read: suspend () -> Fetched<XmltvReadSummary>?): Fetched<XmltvReadSummary>? {
            var answer: Fetched<XmltvReadSummary>? = null
            online { answer = read() }
            return answer
        }

        private suspend fun putInPlace(anyway: Boolean, validators: Validators) = matches.putInPlace(staged, wanted.orEmpty(), anyway) {
            content.swap(staged, clock.now(), if (goesFurther) Validators.NONE else validators)
        }

        private suspend fun addChannel(channel: XmltvChannel) {
            val stored = channel.storable()
            if (stored == null) tooLong++ else channelBatch += stored
            if (channelBatch.size == BATCH) flushChannels()
        }

        private suspend fun addProgramme(programme: XmltvProgramme) {
            languages.see(programme.titles)
            if (wanted == null) {
                flushChannels()
                want(matches.wanted(staged))
            }
            val slot = slots[programme.channelId] ?: return
            val stored = programme.storable(languages)
            if (stored.start >= slot.to) goesFurther = true
            if (stored.end <= slot.from || stored.start >= slot.to) return
            programmeBatch += StagedProgramme(slot.channelId, stored)
            if (programmeBatch.size == BATCH) flushProgrammes()
        }

        /** Keeps from now on the programmes of [channels], each in its window. */
        private suspend fun want(channels: Map<String, KeptWindow>) {
            wanted = channels
            goesFurther = false
            slots = content.channelIds(staged).filterKeys { it in channels }
                .mapValues { (xmltvId, id) ->
                    val window = channels.getValue(xmltvId)
                    Slot(id, from = (now - window.past).toEpochMilliseconds(), to = (now + DAYS_AHEAD.days + window.ahead).toEpochMilliseconds())
                }
        }

        private suspend fun flushChannels() {
            if (channelBatch.isEmpty()) return
            checkSpace()
            channels += content.stageChannels(staged, channelBatch) ?: throw GuideSuperseded()
            channelBatch.clear()
        }

        private suspend fun flushProgrammes() {
            if (programmeBatch.isEmpty()) return
            checkSpace()
            programmes += content.stageProgrammes(staged, programmeBatch) ?: throw GuideSuperseded()
            programmeBatch.clear()
        }

        private fun checkSpace() {
            if (freeSpace() < M3uReader.SPACE_MARGIN) throw XmltvException.NoSpace()
        }
    }

    companion object {
        /**
         * Channels or programmes written, or programmes deleted, in one transaction. Few: an import that runs behind what
         * plays, on a thread that waits for the others, holds every other write back to the end of one.
         */
        const val BATCH = 100

        /** Between the version of the app and the languages, in what the guides were read by. */
        private const val BEFORE_LANGUAGES = " "

        /** Days of programmes kept after now. */
        const val DAYS_AHEAD = 7

        private const val SERVER_ERROR = 500
    }
}
