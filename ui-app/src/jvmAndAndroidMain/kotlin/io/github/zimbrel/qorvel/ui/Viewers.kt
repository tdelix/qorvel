package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.profile.ChildSourceAnswers
import io.github.zimbrel.qorvel.core.profile.NobodyInUse
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.profile.ProfilePins
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.profile.WordsPass
import io.github.zimbrel.qorvel.core.settings.OwnSettings
import io.github.zimbrel.qorvel.tv.Opening
import io.github.zimbrel.qorvel.tv.profiles.AskedPin
import io.github.zimbrel.qorvel.tv.profiles.ForgottenPin
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.profiles.PinWay
import io.github.zimbrel.qorvel.tv.profiles.PinWords
import io.github.zimbrel.qorvel.tv.profiles.ProfileCreation
import io.github.zimbrel.qorvel.tv.profiles.ProfilesSource
import io.github.zimbrel.qorvel.tv.profiles.Wanted
import io.github.zimbrel.qorvel.tv.profiles.end
import io.github.zimbrel.qorvel.tv.profiles.pinToAsk
import io.github.zimbrel.qorvel.tv.profiles.wayPast
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Who watches: the [profile] in use, and what shows its adult channels, null as long as they are hidden. */
data class Viewer(val profile: ViewerProfile, val adults: PinPass? = null)

/**
 * The profiles, the one in use and their PINs, by the rules of the TV. The adult channels are hidden from each start, and again once the
 * profile or the app is left: what shows them is kept nowhere.
 *
 * @param elapsed the time since the device started, its sleep included: a wait after wrong PINs is counted in it.
 * @param words what the 24 words of the vault do for the forgotten PIN of a profile, written by what it is given.
 * @param answers what makes the profile of a child, with what it is shown.
 * @param writing held by whatever is written for the profile in use: it is never another one's by the time it is.
 */
class Viewers internal constructor(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val clock: Clock,
    elapsed: () -> Duration,
    private val writing: Mutex,
    private val warn: (String) -> Unit,
    private val words: suspend (id: String, setPin: suspend (Pin, WordsPass) -> Boolean) -> PinWords = { _, _ -> PinWords.NoVault },
    private val answers: suspend () -> ChildSourceAnswers,
    private val database: suspend () -> QorvelDatabase,
) {
    private val mutableCurrent = MutableStateFlow<Viewer?>(null)

    private val mutableNobody = MutableStateFlow<NobodyInUse?>(null)

    /** Not null while no profile is in use, and [current] is null for it: that of a child was, and was deleted elsewhere. */
    val nobody: StateFlow<NobodyInUse?> = mutableNobody.asStateFlow()

    /** Null until the database is open, and while there is [nobody]. The screens that show channels are to be made again each time it changes. */
    val current: StateFlow<Viewer?> = mutableCurrent.asStateFlow()

    /** The id of the profile whose lists the screens show. */
    internal suspend fun id(): String {
        database()
        return checkNotNull(mutableCurrent.value).profile.id
    }

    /** Shows its adult channels to the profile in use, [pass] being that of its PIN; never to a child. */
    fun showAdults(pass: PinPass) = mutableCurrent.update { if (it == null || it.profile.isChild || it.profile.id != pass.profileId) it else it.copy(adults = pass) }

    /** Hides them again: asked for, or as the app is left. */
    fun hideAdults() = mutableCurrent.update { it?.copy(adults = null) }

    /** Nor are they to be found open when coming back to the profile before. */
    internal fun take(store: ProfileStore) {
        mutableNobody.value = store.nobody()
        val profile = store.currentOrNull()
        mutableCurrent.update { before -> profile?.let { Viewer(it, before?.adults?.takeIf { pass -> pass.profileId == it.id }) } }
    }

    /**
     * Leaves the profile in use as soon as it is no more, deleted on another device: a child's leaves [nobody], an adult's goes to the oldest one. What was
     * asked for it is written first. Of the profile that stays, the languages, the colours, the rating cap and the lock are taken, and count at once as those set
     * here do; [onLanguages] is told of the first. What cannot be read is tried again, and the lowest cap holds until it is: a parent may have just set one.
     */
    internal suspend fun followElsewhere(onLanguages: () -> Unit) {
        var failures = 0
        while (true) {
            // It ends by a failure alone, and tells all of it as it starts again.
            orElse(warn, "profile from elsewhere", Unit) {
                withContext(ioDispatcher) {
                    store().follow().collect {
                        takeElsewhere(onLanguages)
                        failures = 0
                    }
                }
            }
            if (failures >= SOON.size) mutableCurrent.update { it?.copy(profile = it.profile.copy(ratingCap = LOWEST_CAP)) }
            delay(SOON.getOrElse(failures) { (LATER * (failures - SOON.size + 1)).coerceAtMost(LATEST) })
            failures++
        }
    }

    private suspend fun takeElsewhere(onLanguages: () -> Unit) {
        val store = store()
        val areOthers = changes.withLock {
            writing.withLock { if (store.currentOrNull()?.id != mutableCurrent.value?.profile?.id) false.also { take(store) } else takeSettings(store) }
        }
        if (areOthers) onLanguages()
    }

    /** True when its languages are others. */
    private fun takeSettings(store: ProfileStore): Boolean {
        val now = store.currentOrNull() ?: return false
        val former = mutableCurrent.value?.profile ?: return false
        val taken = former.copy(uiLanguage = now.uiLanguage, audioLanguages = now.audioLanguages, subtitleLanguages = now.subtitleLanguages)
        mutableCurrent.update {
            val held = taken.copy(accent = now.accent, background = now.background, ratingCap = now.ratingCap, isChild = now.isChild, hasPin = now.hasPin)
            it?.copy(profile = held, adults = it.adults.takeUnless { now.isChild })
        }
        return taken != former
    }

    private val pins: Opening<ProfilePins> = Opening(scope) { ProfilePins(database(), clock, elapsed, ioDispatcher) }

    private suspend fun store() = ProfileStore(database(), clock)

    /** The profiles, the oldest first, then each time one of them changes. */
    val all: Flow<List<ViewerProfile>> = flow { emitAll(store().follow()) }.retryWhen { e, _ ->
        warn("profiles could not be read: ${e::class.simpleName}")
        delay(1.minutes)
        true
    }.flowOn(ioDispatcher)

    /** How the PIN of the profile [id] is asked for. */
    fun pin(id: String): PinSource = PinSource(
        attempt = { pin -> orElse(warn, "PIN", null) { pins.await().attempt(id, pin) } },
        waitLeft = { orElse(warn, "PIN", Duration.ZERO) { pins.await().waitLeft(id) } },
        ForgottenPin({ wayPast(id) }, { wordsFor(id) }) { to, pass -> use(to, pass) },
    )

    /** Whose PIN is to be asked for before a vault comes to this device, besides those of [given]; null when nobody's is. What writes the vault looks at it again. */
    internal suspend fun pinToEnterVault(given: List<PinPass>): AskedPin? = orElse(warn, "profiles", null) {
        val all = withContext(ioDispatcher) { store().all() }
        current.value?.let { pinToAsk(Wanted.EnterVault, it.profile, all, given.mapTo(HashSet()) { pass -> pass.profileId }) }?.let { AskedPin(it, pin(it.id)) }
    }

    private suspend fun wayPast(id: String): PinWay? = orElse(warn, "profiles", null) {
        val all = withContext(ioDispatcher) { store().all() }
        val using = if (nobody.value != null) null else id()
        wayPast(id, using?.let { all.first { profile -> profile.id == it } }, all, ::pin)
    }

    private suspend fun wordsFor(id: String): PinWords? = orElse(warn, "words", null) {
        words(id) { pin, pass -> changing("PIN by the words") { it.setPin(id, pins.await().secretOf(pin), pass) == ProfileChange.DONE }.await() }
    }

    /**
     * Has the profile [id] be the one in use, with the [pass] a child's profile is left with; false when nothing changed. The adult channels are
     * hidden even then: whoever asked for it was done with them. What was asked for the one before is written first, for it.
     */
    fun use(id: String, pass: PinPass? = null): Deferred<Boolean> {
        hideAdults()
        return changing("profile to use") { writing.withLock { it.use(id, pass) == ProfileChange.DONE } }
    }

    /** Deletes the profile [id] with all that is its own, the one in use too, by [passes]; false when it could not be. */
    fun delete(id: String, passes: List<PinPass> = emptyList()): Deferred<Boolean> = changing("profile to delete") {
        // Taken before anything else is written for the one in use, whichever it is from then on.
        writing.withLock { (it.delete(id, *passes.toTypedArray()) == ProfileChange.DONE).also { isDone -> if (isDone) take(it) } }
    }

    /**
     * Gives the profile in use its first PIN, which then counts as given; null when it could not be, as when it has one, or when that of another adult's is to be among
     * [passes]. Kept, it is so whether the profile can be read again or not.
     */
    fun createPin(pin: Pin, passes: List<PinPass> = emptyList()): Deferred<PinPass?> = scope.async {
        orElse(warn, "new PIN", null) { pins.await().create(id(), pin, passes) }?.also { _ ->
            orElse(warn, "profile in use", Unit) { withContext(ioDispatcher) { store().let { store -> changes.withLock { take(store) } } } }
        }
    }

    /** Has [change] make the colours of the screens of the profile in use, from those it has once what was asked for before is kept. */
    fun changeColors(change: (ChosenColors) -> ChosenColors): Deferred<Boolean> = changingOwn("colours") { store, profile ->
        val chosen = change(ChosenColors.of(profile.accent, profile.background))
        store.setColors(profile.id, chosen.accentCode, chosen.backgroundCode)
    }

    /** Keeps the language [tag] for the screens of the profile in use, null for that of the device. */
    internal fun chooseLanguage(tag: String?): Deferred<Boolean> = changingOwn("language") { store, profile -> store.setUiLanguage(profile.id, tag) }

    /** Keeps the language [tag] of the audio for the profile in use, null for that of its screens, then of the device. */
    internal fun chooseAudio(tag: String?): Deferred<Boolean> =
        changingOwn("audio language") { store, profile -> store.setTrackLanguages(profile.id, tag?.let(::listOf), profile.subtitleLanguages) }

    /** The same for those of the subtitles: none of them when empty, what the device says when null. */
    internal fun chooseSubtitles(tags: List<String>?): Deferred<Boolean> =
        changingOwn("subtitle language") { store, profile -> store.setTrackLanguages(profile.id, profile.audioLanguages, tags) }

    /** Has this device keep the settings [keys] of the profile in use for itself, or take again what the devices share. */
    internal fun setOwn(keys: Set<String>, isOwn: Boolean): Deferred<Boolean> {
        val id = mutableCurrent.value?.profile?.id ?: return CompletableDeferred(false)
        return changing("settings of its own") {
            writing.withLock { OwnSettings(database(), clock).setOwn(id, keys, isOwn) }
            true
        }
    }

    /** What is asked for now is for the one who watches now, whoever does by the time it is written. */
    private fun changingOwn(what: String, change: (ProfileStore, ViewerProfile) -> Unit): Deferred<Boolean> {
        val id = mutableCurrent.value?.profile?.id ?: return CompletableDeferred(false)
        return changing(what) { store -> store.all().firstOrNull { it.id == id }?.let { change(store, it) } != null }
    }

    /** Runs [merge], which says whether two profiles are one from now on, with nothing else written for a profile; the one in use may be another then. */
    internal suspend fun merging(merge: suspend () -> Boolean) {
        changing("profiles to merge") { store -> writing.withLock { merge().also { if (it) take(store) } } }.await()
    }

    /** What the screen of the profiles takes; [use] and [delete] are for the profile in use. */
    val source: ProfilesSource = ProfilesSource(
        all,
        create = { name, childPin, pass ->
            changing("new profile", ProfileCreation.FAILED, { it.isMade }) {
                if (childPin != null) answers().createChild(name, pins.await().secretOf(childPin), pass).end() else if (it.create(name, pass) != null) ProfileCreation.MADE else ProfileCreation.FAILED
            }
        },
        rename = { id, name, pass -> changing("name of a profile") { it.rename(id, name, pass) == ProfileChange.DONE } },
        delete = ::delete,
        pin = ::pin,
        createPin = ::createPin,
        setPin = { id, pin, passes -> changing("PIN to change") { it.setPin(id, pins.await().secretOf(pin), passes) == ProfileChange.DONE } },
        clearPin = { id, pass -> changing("PIN to remove") { it.clearPin(id, pass) == ProfileChange.DONE } },
        cap = { id, years, pass -> changing("rating cap") { it.setRatingCap(id, years, pass) == ProfileChange.DONE } },
    )

    private val changes = Mutex()

    /** One at a time: what the first reads is not to be shown after what the second does. */
    private fun changing(what: String, change: suspend (ProfileStore) -> Boolean): Deferred<Boolean> = changing(what, false, { it }, change)

    private fun <T> changing(what: String, onFailure: T, isDone: (T) -> Boolean, change: suspend (ProfileStore) -> T): Deferred<T> = scope.async {
        withContext(ioDispatcher) { orElse(warn, what, onFailure) { store().let { store -> changes.withLock { change(store).also { if (isDone(it)) take(store) } } } } }
    }

    private companion object {
        /** Between the first tries: what plays goes on meanwhile, and stops under the lowest cap once they are over. */
        val SOON = listOf(200.milliseconds, 1.seconds, 1.seconds, 3.seconds)
        val LATER = 5.seconds
        val LATEST = 1.minutes

        /** Whatever is known to be for an age is above it, and so are the adult channels. */
        const val LOWEST_CAP = 0
    }
}

/** What [read] gives, or [onFailure], the failure being told by its class alone. */
internal suspend fun <T> orElse(warn: (String) -> Unit, what: String, onFailure: T, read: suspend () -> T): T = try {
    read()
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Exception) {
    warn("$what failed: ${e::class.simpleName}")
    onFailure
}
