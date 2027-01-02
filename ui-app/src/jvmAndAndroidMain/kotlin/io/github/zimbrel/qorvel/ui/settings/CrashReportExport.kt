package io.github.zimbrel.qorvel.ui.settings

import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.tv.crash.CrashReports
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import java.io.Writer
import kotlinx.coroutines.Deferred

/** What handing the reports over came to. */
sealed interface CrashHandover {
    /** No crash was kept: there is nothing to hand over. */
    data object None : CrashHandover

    /** Nothing takes them. */
    data object Failed : CrashHandover

    /** They are the viewer's to send, or not; [path] is the file they were saved in, null when there is none that the viewer is to find. */
    data class Done(val path: String?) : CrashHandover
}

/**
 * The [reports] of the crashes, which nothing sends: they are written to be read elsewhere where the viewer asks for it alone.
 *
 * @param allow makes the change given to it where the viewer may set the device: a child gives its PIN.
 * @param open what they are written to, where [share] finds it.
 * @param share hands it over to another app, or to a folder, which the viewer chooses; false when there is none, or it does not take it.
 * @param savedAs the file [share] just made, null when it made none that the viewer is to find.
 */
class CrashReportExport(
    private val reports: CrashReports,
    private val allow: (PinPass?, suspend () -> Boolean) -> Deferred<SettingEnd>,
    private val open: () -> Writer,
    private val share: suspend () -> Boolean,
    private val savedAs: () -> String? = { null },
) {
    @Volatile
    private var isNone = true

    fun write(pass: PinPass?): Deferred<SettingEnd> = allow(pass) {
        val text = reports.all()
        isNone = text == null
        if (text != null) open().use { it.write(text) }
        true
    }

    suspend fun handOver(): CrashHandover = if (isNone) CrashHandover.None else if (share()) CrashHandover.Done(savedAs()) else CrashHandover.Failed
}
