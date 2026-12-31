package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * How the automatic backups go, as long as the app runs: what keeps them starts anew each time that it comes back in front, and would forget what went wrong.
 * [onFailed] is told of what nobody foresaw, and [onStopped] why the backups stopped otherwise: once each, until a backup is written again.
 */
class BackupNews(private val onFailed: (Exception) -> Unit, private val onStopped: (why: String) -> Unit) {
    private val _state = MutableStateFlow(AutomaticBackupState())
    val state: StateFlow<AutomaticBackupState> = _state.asStateFlow()

    /** What was told last, null once the backups go on. */
    private var told: String? = null

    /** The device whose backups they are, null before the first one. */
    private var id: String? = null

    /** What stopped the last backup of the device [id], for what keeps them from now on. Under another identifier it is another device, of which nothing is known. */
    fun lastOf(id: String): AutomaticBackupState.Failure? {
        if (this.id != null && this.id != id) {
            _state.value = AutomaticBackupState()
            told = null
        }
        this.id = id
        return _state.value.failure
    }

    fun failed(e: Exception) {
        _state.update { it.copy(failure = AutomaticBackupState.Failure.OTHER) }
        tell(e.javaClass.name) { onFailed(e) }
    }

    /** Has [state] follow [kept]. Never returns. */
    suspend fun follow(kept: StateFlow<AutomaticBackupState>): Nothing = kept.collect { state ->
        _state.value = state
        when (val failure = state.failure) {
            null -> told = null
            // [failed] tells of it, with what it is.
            AutomaticBackupState.Failure.OTHER -> Unit
            else -> tell(failure.name) { onStopped(failure.name) }
        }
    }

    private inline fun tell(what: String, say: () -> Unit) {
        if (told == what) return
        told = what
        say()
    }
}
