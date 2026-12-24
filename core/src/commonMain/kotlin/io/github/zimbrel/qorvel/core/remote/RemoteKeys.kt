package io.github.zimbrel.qorvel.core.remote

/**
 * Android key codes the default table uses. core cannot read android.view.KeyEvent, so the
 * values are copied from its KEYCODE_* constants; a learned key keeps its raw code.
 */
object RemoteKeys {
    const val BACK = 4
    const val DPAD_UP = 19
    const val DPAD_DOWN = 20
    const val DPAD_LEFT = 21
    const val DPAD_RIGHT = 22
    const val DPAD_CENTER = 23
    const val MENU = 82
    const val SEARCH = 84
    const val MEDIA_PLAY_PAUSE = 85
    const val MEDIA_STOP = 86
    const val MEDIA_REWIND = 89
    const val MEDIA_FAST_FORWARD = 90
    const val MEDIA_PLAY = 126
    const val MEDIA_PAUSE = 127
    const val CHANNEL_UP = 166
    const val CHANNEL_DOWN = 167
    const val GUIDE = 172

    /** The four arrows of the D-pad. */
    val ARROWS: List<Int> = listOf(DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT)

    /** KEYCODE_0 to KEYCODE_9. */
    val DIGITS: List<Int> = (7..16).toList()

    /** KEYCODE_PROG_RED, _GREEN, _YELLOW, _BLUE: free by default. */
    val COLOURS: List<Int> = (183..186).toList()
}
