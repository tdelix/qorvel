package io.github.zimbrel.qorvel.mobile

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Log
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Rect
import androidx.core.content.ContextCompat
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_next_channel
import io.github.zimbrel.qorvel.resources.live_pause_action
import io.github.zimbrel.qorvel.resources.live_play_action
import io.github.zimbrel.qorvel.resources.live_previous_channel
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.ui.live.isWatched
import org.jetbrains.compose.resources.stringResource

/** What the viewer may ask from the small window. */
internal enum class SmallWindowCommand { PREVIOUS, PLAY_PAUSE, NEXT }

/**
 * What the small window would show now.
 *
 * @param opens whether leaving the app opens it.
 * @param names what the screen reader says of each command.
 */
internal data class SmallWindowContent(
    val opens: Boolean,
    val isPaused: Boolean,
    val picture: VideoSize?,
    val names: Map<SmallWindowCommand, String>,
)

/**
 * The small window of the system (picture in picture), in which [activity] goes on with its picture when the viewer leaves the app while it
 * plays: the same activity, surface, engine and stream, in another size. The system opens it by itself from Android 12 on, on the word
 * given beforehand; before, the app asks for it as the viewer leaves. Neither before Android 8 nor on a device that does not offer it:
 * the app then goes behind, as it does when the viewer forbade it in the settings of the system.
 *
 * Its commands reach [onCommand] from [start] to [stop] only.
 */
internal class SmallWindow(private val activity: ComponentActivity, private val onCommand: (SmallWindowCommand) -> Unit) {
    val isOffered: Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private var content: SmallWindowContent? = null
    private var place: Rect? = null
    private var isRefused = true

    private val commands = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            SmallWindowCommand.entries.firstOrNull { actionOf(it) == intent.action }?.let(onCommand)
        }
    }

    /** The activity shows: it takes the commands, and waits for [show] to say whether the window may open. */
    fun start() {
        if (!isOffered) return
        content = null
        isRefused = false
        val asked = IntentFilter().apply { SmallWindowCommand.entries.forEach { addAction(actionOf(it)) } }
        ContextCompat.registerReceiver(activity, commands, asked, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** The activity shows no more: nothing listens, and nothing opens until it is shown again. */
    fun stop() {
        if (!isOffered) return
        refuse()
        activity.unregisterReceiver(commands)
    }

    /** Has the app go behind without the window, until the next [start]. */
    fun refuse() {
        isRefused = true
        update()
    }

    fun show(content: SmallWindowContent) {
        if (this.content == content) return
        this.content = content
        update()
    }

    /** Where the picture is in the window of the app: the small one grows out of it. */
    fun pictureAt(place: Rect) {
        if (this.place == place) return
        this.place = place
        update()
    }

    /** The viewer goes to another app, and not by Back. */
    fun onUserLeaves() {
        // From Android 12 on the system opens the window by itself.
        if (!isOffered || Build.VERSION.SDK_INT < Build.VERSION_CODES.O || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
        val shown = content ?: return
        if (shown.opens && !isRefused) asking { activity.enterPictureInPictureMode(paramsOf(shown)) }
    }

    private fun update() {
        if (!isOffered || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val shown = content ?: return
        asking { activity.setPictureInPictureParams(paramsOf(shown)) }
    }

    /** A system that refuses the window after having offered it leaves the app without it: what plays then stops as the app goes behind. */
    private fun asking(ask: () -> Unit) {
        try {
            ask()
        } catch (e: IllegalStateException) {
            Log.w(LOG_TAG, "no small window", e)
        } catch (e: IllegalArgumentException) {
            Log.w(LOG_TAG, "no small window", e)
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun paramsOf(shown: SmallWindowContent): PictureInPictureParams {
        val params = PictureInPictureParams.Builder().setActions(actionsOf(shown))
        shown.picture?.let { params.setAspectRatio(proportionsOf(it)) }
        place?.takeUnless { it.isEmpty }?.let {
            params.setSourceRectHint(android.graphics.Rect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt()))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) params.setAutoEnterEnabled(shown.opens && !isRefused)
        return params.build()
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun actionsOf(shown: SmallWindowContent): List<RemoteAction> {
        val room = activity.maxNumPictureInPictureActions
        val offered = if (room >= SmallWindowCommand.entries.size) SmallWindowCommand.entries else listOf(SmallWindowCommand.PLAY_PAUSE).take(room)
        return offered.map { command ->
            val name = shown.names[command].orEmpty()
            val sent = PendingIntent.getBroadcast(activity, 0, Intent(actionOf(command)).setPackage(activity.packageName), PendingIntent.FLAG_IMMUTABLE)
            RemoteAction(Icon.createWithResource(activity, signOf(command, shown.isPaused)), name, name, sent)
        }
    }

    private fun actionOf(command: SmallWindowCommand) = "${activity.packageName}.small_window.${command.name}"

    internal companion object {
        private const val LOG_TAG = "QorvelMobile"

        /** The widest window the system takes; its inverse is the narrowest. Beyond, it refuses. */
        private val WIDEST = Rational(239, 100)
        private val NARROWEST = Rational(100, 239)

        /** The proportions of [picture], or the nearest ones the system takes: the picture then keeps its own within them. */
        fun proportionsOf(picture: VideoSize): Rational = Rational(picture.width, picture.height).coerceIn(NARROWEST, WIDEST)

        @DrawableRes
        private fun signOf(command: SmallWindowCommand, isPaused: Boolean): Int = when (command) {
            SmallWindowCommand.PREVIOUS -> R.drawable.small_window_previous
            SmallWindowCommand.PLAY_PAUSE -> if (isPaused) R.drawable.small_window_play else R.drawable.small_window_pause
            SmallWindowCommand.NEXT -> R.drawable.small_window_next
        }
    }
}

/** Keeps [window] told of what plays on [live]; it opens only from the screen of the picture, [isShown], and while the picture moves. */
@Composable
internal fun SmallWindowOf(live: MobileLive, window: SmallWindow, isShown: Boolean) {
    if (!window.isOffered) return
    val session by live.opened.collectAsState()
    val state = session?.state?.collectAsState()?.value
    val playback = session?.playback?.collectAsState()?.value
    val picture by rememberPictureSize(live)
    val isPaused = state?.paused == true
    val content = SmallWindowContent(
        opens = isShown && state != null && playback != null && isWatched(state, playback),
        isPaused = isPaused,
        picture = picture,
        names = mapOf(
            SmallWindowCommand.PREVIOUS to stringResource(Res.string.live_previous_channel),
            SmallWindowCommand.PLAY_PAUSE to stringResource(if (isPaused) Res.string.live_play_action else Res.string.live_pause_action),
            SmallWindowCommand.NEXT to stringResource(Res.string.live_next_channel),
        ),
    )
    SideEffect { window.show(content) }
}
