package io.github.zimbrel.qorvel.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import java.util.UUID

/**
 * The clipboard of Android. Since Android 10 only the app that has the focus is told what is there, so that from behind another one nothing says whether it is still
 * ours: it is left as it is until the app is back. What has a copy already, as the history of a keyboard, keeps it.
 */
class AndroidClipboard(private val context: Context) : SecretClipboard {
    private val manager get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    /** What tells our copy from any other one, without its text being read. */
    private var mark: String? = null

    override suspend fun put(text: String): Boolean = try {
        val own = UUID.randomUUID().toString()
        val clip = ClipData.newPlainText("", text)
        clip.description.extras = PersistableBundle().apply {
            putBoolean(SENSITIVE, true)
            putString(MARK, own)
        }
        manager.setPrimaryClip(clip)
        mark = own
        true
    } catch (_: RuntimeException) {
        // Some devices refuse it by a policy of their own.
        false
    }

    override suspend fun isOurs(): Boolean? = try {
        manager.primaryClipDescription?.let { it.extras?.getString(MARK) == mark && mark != null }
    } catch (_: RuntimeException) {
        null
    }

    override suspend fun clear() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) manager.clearPrimaryClip() else manager.setPrimaryClip(ClipData.newPlainText("", ""))
        } catch (_: RuntimeException) {
            // It stays there: nothing else can be done about it.
        }
        mark = null
    }

    override suspend fun read(): String? = try {
        manager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
    } catch (_: RuntimeException) {
        null
    }

    private companion object {
        /** `ClipDescription.EXTRA_IS_SENSITIVE`, which has a name since Android 13 alone: before, some keyboards read it all the same. */
        const val SENSITIVE = "android.content.extra.IS_SENSITIVE"
        const val MARK = "io.github.zimbrel.qorvel.COPY"
    }
}
