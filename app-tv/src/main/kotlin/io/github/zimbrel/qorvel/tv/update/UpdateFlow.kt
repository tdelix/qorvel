package io.github.zimbrel.qorvel.tv.update

import android.content.Intent
import android.util.Log
import io.github.zimbrel.qorvel.core.update.NotCheckedReason
import io.github.zimbrel.qorvel.core.update.UpdateCheck
import io.github.zimbrel.qorvel.core.update.UpdateOffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** The folder of the downloaded updates; [UpdateDownloader] in the app. */
interface UpdateFiles {
    suspend fun download(offer: UpdateOffer): UpdateDownload

    /** Deletes every downloaded file. */
    suspend fun clear()
}

enum class InstallOutcome { INSTALLED, CANCELLED, NO_SPACE, FAILED, FILE_MISSING }

/** Hands a verified APK to the system; [SessionInstaller] in the app. */
interface UpdateInstaller {
    /** Returns once the system said how it ended; [onConfirmation] receives its confirmation screen meanwhile. */
    suspend fun install(file: File, onConfirmation: (Intent) -> Unit): InstallOutcome

    /** Drops the sessions a killed process left behind. */
    suspend fun abandonStale()
}

/** The system's permission to install apps ("unknown sources"); [AndroidInstallPermission] in the app. */
interface InstallPermission {
    fun granted(): Boolean

    /** The settings screen that grants it, or null when the device has none (often on a TV). */
    fun settingsIntent(): Intent?
}

/** Where the update is; what the screens show of it. */
sealed interface UpdateState {
    /** Nothing to show: not checked yet, nothing newer, no check possible, or put off. */
    data object Idle : UpdateState
    data class Offered(val offer: UpdateOffer) : UpdateState

    /** [settings]: see [InstallPermission.settingsIntent]. */
    data class NeedsPermission(val offer: UpdateOffer, val settings: Intent?) : UpdateState
    data class Downloading(val offer: UpdateOffer) : UpdateState

    /** [confirmation]: the system's screen, to be started by the activity in front; null once started. */
    data class Installing(val offer: UpdateOffer, val confirmation: Intent? = null) : UpdateState
    data class Refused(val offer: UpdateOffer, val reason: DownloadRefusal) : UpdateState

    /** [cancelled]: by the user, on the system's confirmation screen. */
    data class NotInstalled(val cancelled: Boolean) : UpdateState
}

/** What a search asked by the user came to; [BUSY]: a step of the update is under way, nothing was checked. */
enum class UpdateSearch { OFFERED, UP_TO_DATE, NO_ANSWER, FAILED, BUSY }

/**
 * The in-app update from the check to the installation, as one [state] the screens draw.
 * It lives with the process, not the activity. [opened] checks each time the user opens the app, at most once
 * per [CHECK_INTERVAL], or [RETRY_INTERVAL] after a check no server answered or that could not be made; an offer answered by
 * [dismiss] comes back for the same version after [PUT_OFF] or in a new process. [search] checks at once, an offer put off
 * included; one check runs at a time, and an answer is given again for [REUSE] without asking the server. Every step is asked by the user; nothing is retried alone, but the download
 * of a verified file the system cleared from the cache before its installation, once.
 *
 * @param elapsed a time that only grows, sleep of the device included, whatever its clock is set to.
 * @param check looks for an offer; a failure is said nowhere.
 */
class UpdateFlow(
    private val scope: CoroutineScope,
    private val files: UpdateFiles,
    private val installer: UpdateInstaller,
    private val permission: InstallPermission,
    private val elapsed: () -> Duration,
    private val check: suspend () -> UpdateCheck,
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    // Guards [work] and every write of the state: the screens act on the main thread, [work] on the scope's.
    private val lock = Any()
    private var work: Job? = null

    // Null until the first check of the process.
    private var nextCheck: Duration? = null
    private var hasLeftovers = true

    // The answer of the check in flight, and whether the user asked for it: its offer then shows even put off.
    private var pending: Deferred<UpdateCheck?>? = null
    private var isAsked = false
    private var answered: Answered? = null
    private var accepted: UpdateOffer? = null
    private var putOff: PutOff? = null

    /**
     * The app is in front, just started or back. Looks for an update, unless the last check is recent or a
     * step is in progress: a return from the system's settings or confirmation changes nothing here.
     */
    fun opened(): Unit = synchronized(lock) {
        val shown = _state.value
        if (work?.isActive == true || (shown != UpdateState.Idle && shown !is UpdateState.Offered)) return
        val now = elapsed()
        val due = nextCheck
        if (due != null && now < due) return
        nextCheck = now + CHECK_INTERVAL
        startCheck(asked = false)
    }

    /**
     * The user looks for an update now: joins the check in flight, or gives again an answer of less than [REUSE], or checks.
     * An offer shows even put off. Cancelled when the user answers an offer meanwhile.
     */
    fun search(): Deferred<UpdateSearch> = synchronized(lock) {
        if (_state.value.isStep()) return CompletableDeferred(UpdateSearch.BUSY)
        val now = elapsed()
        val fresh = answered?.takeIf { now - it.at < REUSE }?.check
        val answer: Deferred<UpdateCheck?> = when {
            work?.isActive == true -> checkNotNull(pending).also { isAsked = true }
            fresh != null -> CompletableDeferred<UpdateCheck?>(fresh).also { show(fresh, asked = true) }
            else -> {
                nextCheck = now + CHECK_INTERVAL
                startCheck(asked = true)
            }
        }
        scope.async { searchEnd(answer.await()) }
    }

    private fun startCheck(asked: Boolean): Deferred<UpdateCheck?> {
        isAsked = asked
        val answer = CompletableDeferred<UpdateCheck?>()
        pending = answer
        work = scope.launch {
            val own = coroutineContext.job
            val result = checkOnce()
            synchronized(lock) {
                // No server answered, or none was asked: the next return to the app may try again without waiting for the hour.
                if (result == null || (result as? UpdateCheck.NotChecked)?.reason == NotCheckedReason.NETWORK) nextCheck = elapsed() + RETRY_INTERVAL
                if (result != null) answered = Answered(result, elapsed())
                // The user's answer to an offer, given meanwhile, wins over this one.
                if (own.isActive) {
                    show(result, isAsked)
                    answer.complete(result)
                }
            }
        }.also { it.invokeOnCompletion { answer.cancel() } }
        return answer
    }

    // Null: no server was asked.
    private suspend fun checkOnce(): UpdateCheck? = try {
        if (hasLeftovers) {
            dropLeftovers()
            hasLeftovers = false
        }
        check()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The class alone: no message is trusted in a log.
        Log.w(LOG_TAG, "update check skipped: ${e::class.simpleName}")
        null
    }

    // An offer already shown stays when no answer came: it may still be good.
    private fun show(result: UpdateCheck?, asked: Boolean) {
        if (_state.value.isStep()) return
        when (result) {
            is UpdateCheck.Offer -> if (asked || !isPutOff(result.offer)) _state.value = UpdateState.Offered(result.offer)
            UpdateCheck.UpToDate -> _state.value = UpdateState.Idle
            is UpdateCheck.NotChecked, null -> Unit
        }
    }

    private fun searchEnd(result: UpdateCheck?): UpdateSearch = when (result) {
        is UpdateCheck.Offer -> UpdateSearch.OFFERED
        UpdateCheck.UpToDate -> UpdateSearch.UP_TO_DATE
        is UpdateCheck.NotChecked -> if (result.reason == NotCheckedReason.NETWORK) UpdateSearch.NO_ANSWER else UpdateSearch.FAILED
        null -> UpdateSearch.FAILED
    }

    private fun UpdateState.isStep() = isUnderWay

    // A process replaced by its update, or killed, never deleted its file nor its session.
    private suspend fun dropLeftovers() {
        installer.abandonStale()
        files.clear()
    }

    private fun isPutOff(offer: UpdateOffer): Boolean = synchronized(lock) {
        putOff?.let { it.versionCode == offer.versionCode && elapsed() - it.at < PUT_OFF } ?: false
    }

    /** Downloads and installs the offer shown, or the one that was refused; asks for the permission first. */
    fun install(): Unit = synchronized(lock) {
        when (val current = _state.value) {
            is UpdateState.Offered -> installIfAllowed(current.offer)
            is UpdateState.Refused -> installIfAllowed(current.offer)
            else -> Unit
        }
    }

    /** Reads the permission again, the user being back from the settings; goes on once it is granted. */
    fun permissionReturned(): Unit = synchronized(lock) {
        val current = _state.value
        if (current is UpdateState.NeedsPermission && permission.granted()) downloadThenInstall(current.offer)
    }

    /** The confirmation of [UpdateState.Installing] was [started], or could not be: the installation then fails. */
    fun confirmationLaunched(started: Boolean): Unit = synchronized(lock) {
        val current = _state.value as? UpdateState.Installing ?: return
        if (started) {
            _state.value = current.copy(confirmation = null)
        } else {
            work?.cancel()
            _state.value = UpdateState.NotInstalled(cancelled = false)
        }
    }

    /** Puts the offer off, also by closing a message or giving up the download or installation in progress. */
    fun dismiss(): Unit = synchronized(lock) {
        work?.cancel()
        val answered = (_state.value as? UpdateState.Offered)?.offer ?: accepted
        putOff = answered?.let { PutOff(it.versionCode, elapsed()) }
        _state.value = UpdateState.Idle
    }

    private fun installIfAllowed(offer: UpdateOffer) {
        // A check may be running behind the offer: the user's answer wins over its result.
        work?.cancel()
        accepted = offer
        if (permission.granted()) {
            downloadThenInstall(offer)
        } else {
            _state.value = UpdateState.NeedsPermission(offer, permission.settingsIntent())
        }
    }

    private fun downloadThenInstall(offer: UpdateOffer) {
        _state.value = UpdateState.Downloading(offer)
        work { show ->
            // Cleared before the end is shown: a new try must not lose its file to this one.
            val end = try {
                endOf(offer, show)
            } finally {
                withContext(NonCancellable) { files.clear() }
            }
            show(end)
        }
    }

    private suspend fun endOf(offer: UpdateOffer, show: (UpdateState) -> Unit): UpdateState {
        repeat(DOWNLOADS) {
            show(UpdateState.Downloading(offer))
            val file = when (val download = files.download(offer)) {
                is UpdateDownload.Refused -> return UpdateState.Refused(offer, download.reason)
                is UpdateDownload.Verified -> download.file
            }
            show(UpdateState.Installing(offer))
            when (installer.install(file) { show(UpdateState.Installing(offer, it)) }) {
                InstallOutcome.INSTALLED -> return UpdateState.Idle
                InstallOutcome.CANCELLED -> return UpdateState.NotInstalled(cancelled = true)
                InstallOutcome.NO_SPACE -> return UpdateState.Refused(offer, DownloadRefusal.NO_SPACE)
                InstallOutcome.FAILED -> return UpdateState.NotInstalled(cancelled = false)
                InstallOutcome.FILE_MISSING -> Unit
            }
        }
        return UpdateState.NotInstalled(cancelled = false)
    }

    // A cancelled work shows nothing more: [dismiss] already wrote the state that stays.
    private fun work(block: suspend (show: (UpdateState) -> Unit) -> Unit) {
        work = scope.launch {
            val own = coroutineContext.job
            block { next -> synchronized(lock) { if (own.isActive) _state.value = next } }
        }
    }

    private class PutOff(val versionCode: Int, val at: Duration)

    private class Answered(val check: UpdateCheck, val at: Duration)

    companion object {
        val CHECK_INTERVAL = 1.hours
        val RETRY_INTERVAL = 1.minutes
        val PUT_OFF = 24.hours

        /** How long an answer is given again to a search, whatever it was: no burst of requests to the server. */
        val REUSE = 1.minutes

        private const val LOG_TAG = "QorvelUpdate"

        /** The asked download, and one more for a file cleared from the cache. */
        private const val DOWNLOADS = 2
    }
}

/** A permission is asked, a file comes or is being installed: what is on screen then is the update's. */
val UpdateState.isUnderWay get() = this is UpdateState.NeedsPermission || this is UpdateState.Downloading || this is UpdateState.Installing
