package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.refresh.GuideAddress
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.refresh.RefreshPlan
import io.github.zimbrel.qorvel.core.refresh.isGuideAddress
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.sync.Outbox
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Instant

/** Where the link between a source and a guide comes from. */
enum class GuideOrigin {
    /** Announced by the source: the list, or the Xtream account. */
    ANNOUNCED,

    /** Set by the user. */
    MANUAL,
}

/** Guide [guideId] serves source [sourceId]. */
data class GuideLink(val sourceId: String, val guideId: String, val origin: GuideOrigin)

/**
 * A guide the user keeps. [url] is null when the vault no longer decrypts it (a lost key, a MEMORY_ONLY
 * vault after a restart): it is to be asked again, the rest of the guide holds. [host] then names it, when
 * the address has a plain one.
 */
class Guide(
    val id: String,
    val host: String?,
    val url: String?,
    val offsetMinutes: Int,
    val refreshIntervalMs: Long,
    val etag: String?,
    val lastModified: String?,
    val lastCheckedAt: Long?,
    val lastRefreshedAt: Long?,
    /** The source that announced it, deleted since maybe; null for a guide the user added. */
    val announcedBy: String?,
    /** Why its last import gave nothing, null when it did. */
    val failure: RefreshFailure? = null,
) {
    // Never the address, which often carries the account.
    override fun toString(): String = "Guide(id=$id, readable=${url != null})"
}

class GuidesAndLinks(val guides: List<Guide>, val links: List<GuideLink>)

/** A guide opened to be imported or followed; [addressCipher] tells later whether its address is still the same. */
internal class OpenedGuide(val guide: Guide, val addressCipher: ByteArray)

/**
 * The guides of the user and their links to the sources. Addresses are
 * encrypted by [vault] as whole columns. Times are UTC milliseconds from [clock].
 * A link made or lost has the channels of its source matched again by [matcher]: both or neither, whatever
 * becomes of the caller.
 */
class GuideStore(
    private val database: QorvelDatabase,
    private val vault: SecretVault,
    private val matcher: EpgMatchStore,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
) {
    private val guides = database.epgSourceQueries
    private val links = database.sourceEpgQueries
    private val sources = database.sourceQueries
    private val programmes = database.programmeQueries
    private val outbox = Outbox(database)
    private val ends = GuideEnds(database)

    /** Adds a guide and returns its identifier; an empty or oversized [url] is an [IllegalArgumentException]. */
    suspend fun add(url: String, offsetMinutes: Int = 0, refreshIntervalMs: Long = DEFAULT_REFRESH_INTERVAL_MS): String {
        check(url)
        return withContext(ioContext) {
            val id = newRecordId()
            val cipher = vault.encrypt(url)
            guides.transaction { insert(id, url, cipher, offsetMinutes, refreshIntervalMs, announcedBy = null) }
            id
        }
    }

    suspend fun get(id: String): Guide? = withContext(ioContext) { guides.selectById(id).executeAsOneOrNull()?.toGuide() }

    internal suspend fun open(id: String): OpenedGuide? = withContext(ioContext) {
        guides.selectById(id).executeAsOneOrNull()?.let { OpenedGuide(it.toGuide(), it.url_cipher) }
    }

    /**
     * Adds the guide [sourceId] announces at [url], linked to it, both or neither; null when the source was
     * deleted meanwhile. It is then to be matched by [link].
     */
    internal suspend fun addAnnounced(sourceId: String, url: String): String? {
        check(url)
        return withContext(ioContext) {
            val id = newRecordId()
            val cipher = vault.encrypt(url)
            database.transactionWithResult {
                if (sources.selectById(sourceId).executeAsOneOrNull() == null) return@transactionWithResult null
                insert(id, url, cipher, offsetMinutes = 0, DEFAULT_REFRESH_INTERVAL_MS, announcedBy = sourceId)
                links.replace(sourceId, id, GuideOrigin.ANNOUNCED)
                outbox.noteLink(sourceId, id, now())
                id
            }
        }
    }

    private fun now() = clock.now().toEpochMilliseconds()

    /** Runs [write], given the time, on guide [id], and notes what it changed. In a transaction. */
    private fun change(id: String, write: (now: Long) -> Unit) = now().let { outbox.noting(SharedRecord.Guide(id), atMillis = it) { write(it) } }

    /** In a transaction: the dates of the others are read in it. */
    private fun insert(id: String, url: String, cipher: ByteArray, offsetMinutes: Int, refreshIntervalMs: Long, announcedBy: String?) {
        change(id) { now ->
            val createdAt = dateApart(now, guides.selectAll().executeAsList().map { it.created_at })
            guides.insert(id, guideHostOf(url), cipher, offsetMinutes.toLong(), refreshIntervalMs, createdAt, now, announcedBy)
        }
    }

    /** Every guide, in the order they were added. */
    suspend fun all(): List<Guide> = openAll().map { it.guide }

    internal suspend fun openAll(): List<OpenedGuide> =
        withContext(ioContext) { guides.selectAll().executeAsList().map { OpenedGuide(it.toGuide(), it.url_cipher) } }

    /**
     * Replaces what the user sets on guide [id]; does nothing once it is deleted. Without [newUrl] the address
     * stays, readable or not. With it, what the last fetch gave is forgotten: it spoke of another address; and the
     * guide is the user's from now on, whoever announced it.
     */
    suspend fun update(id: String, offsetMinutes: Int, refreshIntervalMs: Long, newUrl: String? = null) {
        newUrl?.let(::check)
        withContext(ioContext) {
            val cipher = newUrl?.let { vault.encrypt(it) }
            database.transaction {
                // It moves what is to be kept of the guide.
                val isMoved = guides.selectById(id).executeAsOneOrNull()?.offset_minutes != offsetMinutes.toLong()
                if (isMoved) guides.expire(id)
                change(id) { now ->
                    guides.updateSettings(offsetMinutes.toLong(), refreshIntervalMs, now, id)
                    if (cipher != null) guides.replaceAddress(guideHostOf(newUrl), cipher, announced_by = null, id = id)
                }
            }
        }
    }

    /** Guide [id] lacks something: it is due at once, unless it waits after a failure. */
    suspend fun expire(id: String) {
        withContext(ioContext) { guides.expireNow(id) }
    }

    /**
     * Gives guide [opened] the [url] its source now announces, in place of the one it was opened with; nothing else
     * of it changes, its origin included. False when it was deleted or given another address meanwhile.
     */
    internal suspend fun follow(opened: OpenedGuide, url: String): Boolean {
        check(url)
        return withContext(ioContext) {
            val cipher = vault.encrypt(url)
            val id = opened.guide.id
            database.transactionWithResult {
                val current = guides.selectById(id).executeAsOneOrNull()
                val unchanged = current != null && current.url_cipher.contentEquals(opened.addressCipher)
                if (unchanged) change(id) { guides.replaceAddress(guideHostOf(url), cipher, current.announced_by, id) }
                unchanged
            }
        }
    }

    /**
     * Deletes guide [id], its links and its matches together; foreign keys are not enforced by the drivers. Its content
     * belongs to no guide from then on: too long to delete here, it goes by [GuideContentStore.purgeOrphans], at the
     * next import of a guide or the next start.
     */
    suspend fun delete(id: String) = withContext(NonCancellable) {
        val users = withContext(ioContext) { database.transactionWithResult { deleteAll(id) } }
        // Another linked guide may carry the same channels.
        users.forEach { matcher.rematch(it) }
    }

    /** Returns the sources that used the guide. */
    private fun deleteAll(id: String): List<String> {
        var users = emptyList<String>()
        change(id) { users = database.dropGuide(id) }
        users.forEach { outbox.noteLink(it, id, now()) }
        return users
    }

    /**
     * Links guide [guideId] to source [sourceId]; linked already, the link takes [origin]. False, and nothing
     * written, when either was deleted meanwhile. A guide imported before holds no programme of the channels
     * only this source has: it is then due again.
     */
    suspend fun link(sourceId: String, guideId: String, origin: GuideOrigin): Boolean = withContext(NonCancellable) {
        val linked = withContext(ioContext) {
            database.transactionWithResult {
                val bothExist = sources.selectById(sourceId).executeAsOneOrNull() != null &&
                    guides.selectById(guideId).executeAsOneOrNull() != null
                if (bothExist) {
                    if (links.selectBySource(sourceId).executeAsList().none { it.epg_source_id == guideId }) guides.expireNow(guideId)
                    links.replace(sourceId, guideId, origin)
                    outbox.noteLink(sourceId, guideId, now())
                }
                bothExist
            }
        }
        if (linked) matcher.rematch(sourceId)
        linked
    }

    /**
     * Unlinks guide [guideId] from source [sourceId] and forgets the matches it gave; another linked guide may
     * then take its channels.
     */
    suspend fun unlink(sourceId: String, guideId: String) = withContext(NonCancellable) {
        withContext(ioContext) {
            database.transaction {
                database.dropLink(sourceId, guideId)
                outbox.noteLink(sourceId, guideId, now())
            }
        }
        matcher.rematch(sourceId)
    }

    /** The guides source [sourceId] uses. */
    suspend fun guidesOf(sourceId: String): List<GuideLink> =
        withContext(ioContext) { links.selectBySource(sourceId, ::GuideLink).executeAsList() }

    /** Every guide and every link, now and after each change of either. */
    fun observe(): Flow<GuidesAndLinks> = guides.selectPlans().changes().map { GuidesAndLinks(all(), withContext(ioContext) { links.selectAll(::GuideLink).executeAsList() }) }

    /** When each guide is to be imported again, those of no source left out: they have nothing to keep. */
    suspend fun plans(): List<RefreshPlan> = withContext(ioContext) {
        guides.selectPlans { id, interval, refreshedAt, checkedAt, failures ->
            RefreshPlan(id, interval, refreshedAt, createdAt = null, checkedAt, failures)
        }.executeAsList()
    }

    /** [plans], now and after each change of a guide or of a link. */
    fun observePlans(): Flow<List<RefreshPlan>> = guides.selectPlans().changes().map { plans() }

    /** Whether guide [id] holds any programme, were they all over: without one it shows nothing. */
    suspend fun hasProgrammes(id: String): Boolean =
        withContext(ioContext) { programmes.selectLastStart(id).executeAsOne().max != null }

    /** Whether half of the channels guide [id] had programmes for, as it was last imported, have none left at [now]: their lines are empty. */
    suspend fun hasEnded(id: String, now: Instant): Boolean = withContext(ioContext) { ends.of(id)?.let { it <= now.toEpochMilliseconds() } ?: false }

    /** The sources that use guide [guideId]. */
    suspend fun sourcesUsing(guideId: String): List<GuideLink> =
        withContext(ioContext) { links.selectByGuide(guideId, ::GuideLink).executeAsList() }

    private suspend fun Epg_source.toGuide() = Guide(
        id = id,
        host = host,
        url = decryptOrNull(url_cipher),
        offsetMinutes = offset_minutes.toInt(),
        refreshIntervalMs = refresh_interval_ms,
        etag = etag,
        lastModified = last_modified,
        lastCheckedAt = last_checked_at,
        lastRefreshedAt = last_refreshed_at,
        announcedBy = announced_by,
        failure = failure,
    )

    private suspend fun decryptOrNull(cipher: ByteArray): String? = try {
        vault.decrypt(cipher)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** The messages never quote the value. */
    private fun check(url: String) {
        require(isGuideAddress(url)) { "not the address of a guide" }
    }

    /**
     * Of the guides of one announcement of a source at one address, one stays, the same on every device: two devices may have added it, neither knowing
     * of the other. It takes the links of the others, and what the user set on one of them unless it was set there.
     */
    internal suspend fun dropTwins() {
        all().mapNotNull { guide -> guide.announcedBy?.let { source -> guide.url?.let(GuideAddress::parse)?.let { (source to it) to guide } } }
            .groupBy({ it.first }, { it.second }).values.filter { it.size > 1 }.forEach { guides ->
                val twins = guides.sortedBy { it.id }
                val kept = twins.first()
                val offset = twins.map { it.offsetMinutes }.firstOrNull { it != 0 } ?: 0
                val interval = twins.map { it.refreshIntervalMs }.firstOrNull { it != DEFAULT_REFRESH_INTERVAL_MS } ?: DEFAULT_REFRESH_INTERVAL_MS
                if (offset != kept.offsetMinutes || interval != kept.refreshIntervalMs) update(kept.id, offset, interval)
                val served = sourcesUsing(kept.id).mapTo(HashSet()) { it.sourceId }
                twins.drop(1).forEach { twin ->
                    sourcesUsing(twin.id).filter { served.add(it.sourceId) }.forEach { link(it.sourceId, kept.id, it.origin) }
                    delete(twin.id)
                }
            }
    }

    companion object {
        /** 12 hours: a guide gains a day at a time. */
        const val DEFAULT_REFRESH_INTERVAL_MS = 43_200_000L
    }
}

/** The host of [url], null when it holds anything else, such as a user and a password. */
internal fun guideHostOf(url: String): String? {
    val pathStart = url.indexOfAny(charArrayOf('/', '?', '#'), startIndex = url.indexOf("://") + 3)
    return SourceAddress.parse(if (pathStart < 0) url else url.substring(0, pathStart))?.host
}

/** Deletes guide [id], its links and its matches, and returns the sources that used it. In a transaction. */
internal fun QorvelDatabase.dropGuide(id: String): List<String> {
    val users = sourceEpgQueries.selectByGuide(id).executeAsList().map { it.source_id }
    epgMatchQueries.deleteByGuide(id)
    sourceEpgQueries.deleteByGuide(id)
    epgSourceQueries.deleteById(id)
    users.forEach(::leaveGuide)
    return users
}

/** Unlinks guide [guideId] from source [sourceId], and forgets the matches it gave. In a transaction. */
internal fun QorvelDatabase.dropLink(sourceId: String, guideId: String) {
    epgMatchQueries.deleteByLink(sourceId, guideId)
    sourceEpgQueries.delete(sourceId, guideId)
    leaveGuide(sourceId)
}

/**
 * In the transaction a guide of [sourceId] goes in. Its other guides may take its channels, once matched again after that:
 * downloaded whole, the next of them makes up for an app killed in between.
 */
private fun QorvelDatabase.leaveGuide(sourceId: String) {
    askClassification(sourceId)
    epgSourceQueries.forgetValidatorsOf(sourceId)
}
