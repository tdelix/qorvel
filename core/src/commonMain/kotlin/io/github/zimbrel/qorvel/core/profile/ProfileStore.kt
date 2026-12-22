package io.github.zimbrel.qorvel.core.profile

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import io.github.zimbrel.qorvel.core.db.newRecordId
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.overlay.PinDigest
import io.github.zimbrel.qorvel.core.overlay.ProfileContent
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.settings.OwnSettingStore
import io.github.zimbrel.qorvel.core.sync.Outbox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.time.Clock

/**
 * Stored name of the profile created at first launch: a key, never display text, since profiles
 * sync between devices in different languages. The screens translate it.
 */
const val DEFAULT_PROFILE_NAME = "@default"

/**
 * A viewer profile. [uiLanguage] is the BCP 47 tag of the interface, null to follow the system. [audioLanguages] and
 * [subtitleLanguages] are those of the tracks to play, the most wanted first: none when empty, the system's when null.
 */
data class ViewerProfile(
    val id: String,
    val name: String,
    val uiLanguage: String?,
    val audioLanguages: List<String>? = null,
    val subtitleLanguages: List<String>? = null,
    /** A child's: what it hides is shown again, and it is left, with its PIN alone. */
    val isChild: Boolean = false,
    /** Without one, its adult channels stay hidden until it is given one. */
    val hasPin: Boolean = false,
    /** The highest age of the programmes it watches without its PIN, all of them when null. One with a cap always has a PIN. */
    val ratingCap: Int? = null,
    /** The colours of its screens, as [ProfileStore.setColors] took them; null for the original ones. */
    val accent: String? = null,
    val background: String? = null,
) {
    /** Whether its own PIN is enough to leave a child's profile for it. */
    val isWayOut: Boolean get() = !isChild && hasPin
}

/** What became of a change of the profiles. */
enum class ProfileChange {
    DONE,

    /** The profile is gone: nothing changed. */
    GONE,

    /** It asks for a PIN that was not given, that of a child's profile in use above all: nothing changed. */
    LOCKED,

    /** It has no PIN, and this would lock it for good: nothing changed. */
    NO_PIN,

    /** No adult's profile would be left: nothing changed. */
    LAST,

    /** The PIN is what locks a child's profile or a rating cap: nothing changed. */
    NEEDED,
}

/**
 * Viewer profiles. Times are UTC milliseconds from [clock]. Every call blocks on the database:
 * callers run it on their injected I/O dispatcher, never on the main thread.
 */
class ProfileStore(
    private val database: QorvelDatabase,
    private val clock: Clock,
    private val newId: () -> String = ::newRecordId,
) {
    private val queries = database.profileQueries
    private val settings = DeviceSettingStore(database, clock)
    private val overlay = OverlayRows(database)
    private val outbox = Outbox(database)

    /**
     * Creates the default profile when the database has none; inserts nothing once one exists. The check
     * and the insert are one statement, so launches racing on the same file never create two profiles; a
     * locked database surfaces as the driver's exception, which the caller handles like any write error.
     */
    fun ensureDefault() {
        val id = newId()
        change(id) { now -> queries.insertIfEmpty(id, DEFAULT_PROFILE_NAME, created_at = now, updated_at = now) }
    }

    /** Every language a profile reads or listens to, as BCP 47 tags; those of [device] where it follows the device. */
    fun languages(device: List<String>): Set<String> = queries.selectAll().executeAsList()
        .flatMap { listOf(it.ui_language, it.audio_languages, it.subtitle_languages) }
        .flatMap { it?.let(::listed) ?: device }.toSet()

    private fun listed(tags: String): List<String> = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** The profiles, the oldest first. [ensureDefault] comes before: there is always one. */
    fun all(): List<ViewerProfile> = queries.selectAll().executeAsList()
        .map { ViewerProfile(it.id, it.name, it.ui_language, it.audio_languages?.let(::listed), it.subtitle_languages?.let(::listed), it.is_child, it.has_pin, it.rating_cap?.toInt(), it.accent, it.background) }

    /** [all], then each time one of them changes. It blocks where it is collected, as the calls do. */
    fun follow(): Flow<List<ViewerProfile>> = queries.selectAll().changes().map { all() }.distinctUntilChanged()

    /** The profile in use on this device: the last one given to [use], the oldest one before that or once it is gone. */
    fun current(): ViewerProfile = database.transactionWithResult {
        val chosen = settings.get(IN_USE)
        all().let { all -> all.firstOrNull { it.id == chosen } ?: all.first() }
    }

    /**
     * Profile [id] is the one in use from then on, after a restart too. Leaving a child's profile asks for [pass], that of its PIN;
     * so does, from there, every change of the profiles. For when that one is forgotten, the pass of the adult's profile it is left for does
     * as well, for this alone: an adult's without a PIN would let the child out.
     */
    fun use(id: String, pass: PinPass? = null): ProfileChange = database.transactionWithResult {
        val wanted = all().firstOrNull { it.id == id }
        when {
            wanted == null -> ProfileChange.GONE
            current().id != id && isLocked(pass) && !(wanted.isWayOut && pass?.profileId == id) -> ProfileChange.LOCKED
            else -> ProfileChange.DONE.also { settings.put(IN_USE, id) }
        }
    }

    /** Adds a profile called [name], which has none of what the others have: it follows the system and the lists of the providers. Returns its id, null when [pass] is missing. */
    fun create(name: String, pass: PinPass? = null): String? = add(pass) { id, now -> queries.insert(id, named(name), created_at = now, updated_at = now) }

    /** [create] for a child: the PIN of [secret] is asked for what the profile locks, from the start. */
    fun createChild(name: String, secret: PinSecret, pass: PinPass? = null): String? =
        add(pass) { id, now -> queries.insertChild(id, named(name), secret.hash, secret.salt, created_at = now, updated_at = now) }

    private fun add(pass: PinPass?, insert: (id: String, now: Long) -> Unit): String? = database.transactionWithResult {
        if (isLocked(pass)) null else newId().also { id -> change(id) { now -> insert(id, now) } }
    }

    /** Runs [write], given the time, on profile [id], and notes what it changed. */
    private fun change(id: String, write: (now: Long) -> Unit) = database.transaction {
        val now = clock.now().toEpochMilliseconds()
        outbox.noting(SharedRecord.Profile(id), atMillis = now) { write(now) }
    }

    /** Whether the profile in use is a child's, and [pass] not that of its PIN. */
    private fun isLocked(pass: PinPass?): Boolean = current().let { it.isChild && it.id != pass?.profileId }

    fun rename(id: String, name: String, pass: PinPass? = null): ProfileChange = database.transactionWithResult {
        val called = named(name)
        when {
            all().none { it.id == id } -> ProfileChange.GONE
            isLocked(pass) -> ProfileChange.LOCKED
            else -> ProfileChange.DONE.also { change(id) { queries.rename(called, it, id) } }
        }
    }

    /**
     * Profile [id] watches nothing meant for more than [cap] years without its PIN from then on, or everything when null. It needs a PIN
     * first. The profile in use does not change its own cap without [pass]; like a name, it is changed from another one that is no child's.
     */
    fun setRatingCap(id: String, cap: Int?, pass: PinPass? = null): ProfileChange = database.transactionWithResult {
        val profile = all().firstOrNull { it.id == id }
        when {
            profile == null -> ProfileChange.GONE
            isLocked(pass) || (profile.ratingCap != null && current().id == id && pass?.profileId != id) -> ProfileChange.LOCKED
            cap != null && !profile.hasPin -> ProfileChange.NO_PIN
            else -> ProfileChange.DONE.also { change(id) { queries.setRatingCap(cap?.toLong(), it, id) } }
        }
    }

    /**
     * Gives profile [id] the PIN of [secret], whatever it had; its tries start again. The one in use changes its own with [pass], that of the
     * former. Another one, whose PIN may be forgotten, is given its own from an adult's profile alone, [pass] being that of this one if it has a PIN.
     */
    fun setPin(id: String, secret: PinSecret, pass: PinPass? = null): ProfileChange = database.transactionWithResult {
        val current = current()
        when {
            all().none { it.id == id } -> ProfileChange.GONE
            (current.isChild && current.id != id) || (current.hasPin && pass?.profileId != current.id) -> ProfileChange.LOCKED
            else -> ProfileChange.DONE.also { change(id) { queries.setPin(secret.hash, secret.salt, it, id) } }
        }
    }

    /**
     * Takes the PIN of profile [id] away, with [pass], that of this PIN. Not from a child's profile, nor where the PIN is what locks: a child's, or
     * one with a rating cap.
     */
    fun clearPin(id: String, pass: PinPass? = null): ProfileChange = database.transactionWithResult {
        val profile = all().firstOrNull { it.id == id }
        when {
            profile == null -> ProfileChange.GONE
            profile.isChild || profile.ratingCap != null -> ProfileChange.NEEDED
            current().isChild || (profile.hasPin && pass?.profileId != id) -> ProfileChange.LOCKED
            else -> ProfileChange.DONE.also { change(id) { queries.setPin(null, null, it, id) } }
        }
    }

    /**
     * Deletes profile [id] with all that is its own, for good: its organisation of the list, what it watched, its reminders. What the
     * household shares stays, and the profile is noted as deleted for the other devices, which must not bring it back. One that has a PIN goes with its pass among [passes], beside that of the profile in use when it is a child's.
     */
    fun delete(id: String, vararg passes: PinPass): ProfileChange = delete(id, passes.asList()) {}

    /**
     * [delete] of profile [id], once [move] gave what is its own to profile [keptId], in the same transaction. That one is in use from then on where [id]
     * was, hence asks for its pass as well when it has a PIN.
     */
    internal fun deleteInto(keptId: String, id: String, passes: List<PinPass>, move: () -> Unit): ProfileChange = database.transactionWithResult {
        val kept = all().firstOrNull { it.id == keptId } ?: return@transactionWithResult ProfileChange.GONE
        if (kept.hasPin && passes.none { it.profileId == keptId }) return@transactionWithResult ProfileChange.LOCKED
        delete(id, passes) {
            move()
            giveWay(id, keptId)
        }
    }

    /** Has profile [keptId] in use where [id] is, which goes away: but one that asks for a PIN is not entered from one that did not. In a transaction. */
    internal fun giveWay(id: String, keptId: String) {
        val (gone, kept) = all().let { all -> all.firstOrNull { it.id == id } to all.firstOrNull { it.id == keptId } }
        if (gone != null && kept != null && settings.get(IN_USE) == id && (gone.hasPin || !kept.hasPin)) settings.put(IN_USE, keptId)
    }

    private fun delete(id: String, passes: List<PinPass>, before: () -> Unit): ProfileChange = database.transactionWithResult {
        val all = all()
        val profile = all.firstOrNull { it.id == id }
        when {
            profile == null -> ProfileChange.GONE
            (isLocked(null) && passes.all(::isLocked)) || (profile.hasPin && passes.none { it.profileId == id }) -> ProfileChange.LOCKED
            all.none { it.id != id && !it.isChild } -> ProfileChange.LAST
            else -> ProfileChange.DONE.also {
                before()
                deleteReceived(id)
                overlay.markDeleted(OverlayRecord.DeletedProfiles, id, clock.now().toEpochMilliseconds())
            }
        }
    }

    /** Deletes profile [id] with all that is its own, for nobody to be told: another device did it. In a transaction; the profile last, as the others refer to it. */
    internal fun deleteReceived(id: String) {
        overlay.deleteProfile(id)
        database.historyQueries.deleteByProfile(id)
        database.movieResumeQueries.deleteByProfile(id)
        database.reminderQueries.deleteByProfile(id)
        database.effectiveListQueries.deleteByProfile(id)
        OwnSettingStore(settings).forgetProfile(id)
        if (settings.get(IN_USE) == id) database.deviceSettingQueries.deleteByKey(IN_USE)
        queries.deleteById(id)
    }

    /** Writes profile [id] as another device or a backup describes it, for nobody to be told; adds it if there is none. In a transaction. */
    internal fun receive(id: String, content: ProfileContent) {
        val now = clock.now().toEpochMilliseconds()
        if (queries.selectIsChild(id).executeAsOneOrNull() == null) queries.insert(id, content.name, content.createdAt, now)
        val former = queries.selectPin(id) { hash, salt, _, _ -> PinDigest(hash?.toHexString().orEmpty(), salt?.toHexString().orEmpty()) }.executeAsOne()
        val pin = content.pin
        if ((pin ?: PinDigest("", "")) != former) queries.setPin(pin?.hash?.hexToByteArray(), pin?.salt?.hexToByteArray(), now, id)
        queries.receive(
            content.name, content.isChild, content.ratingCap?.toLong(), content.uiLanguage, content.audioLanguages, content.subtitleLanguages, content.accent,
            content.background, now, id,
        )
    }

    private fun named(typed: String): String = typed.trim().also { require(it.isNotEmpty()) { "An empty name" } }

    /** Stores the languages of the tracks of profile [id], the most wanted first; null follows the system. */
    fun setTrackLanguages(id: String, audio: List<String>?, subtitles: List<String>?) =
        change(id) { queries.setTrackLanguages(audio?.joinToString(","), subtitles?.joinToString(","), it, id) }

    /** Stores the interface language of profile [id]; null follows the system. */
    fun setUiLanguage(id: String, tag: String?) = change(id) { queries.setUiLanguage(tag, it, id) }

    /** Stores the colours of the screens of profile [id], the [accent] as `#rrggbb` and the [background] by its name; null for the original one. */
    fun setColors(id: String, accent: String?, background: String?) = change(id) { queries.setColors(accent, background, it, id) }

    private companion object {
        /** Of this device: a TV in a child's room stays on the child's profile, whatever the others show. */
        const val IN_USE = "profile_in_use"
    }
}
