package io.github.zimbrel.qorvel.tv.remote

import android.view.KeyEvent
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import org.junit.Assert.assertEquals
import org.junit.Test

/** core copies the Android key codes it cannot read: each copy must equal KeyEvent's own. */
class RemoteKeysTest {

    @Test
    fun eachKeyEqualsItsAndroidKeyCode() {
        assertEquals(KeyEvent.KEYCODE_BACK, RemoteKeys.BACK)
        assertEquals(KeyEvent.KEYCODE_DPAD_UP, RemoteKeys.DPAD_UP)
        assertEquals(KeyEvent.KEYCODE_DPAD_DOWN, RemoteKeys.DPAD_DOWN)
        assertEquals(KeyEvent.KEYCODE_DPAD_LEFT, RemoteKeys.DPAD_LEFT)
        assertEquals(KeyEvent.KEYCODE_DPAD_RIGHT, RemoteKeys.DPAD_RIGHT)
        assertEquals(KeyEvent.KEYCODE_DPAD_CENTER, RemoteKeys.DPAD_CENTER)
        assertEquals(KeyEvent.KEYCODE_MENU, RemoteKeys.MENU)
        assertEquals(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, RemoteKeys.MEDIA_PLAY_PAUSE)
        assertEquals(KeyEvent.KEYCODE_MEDIA_PLAY, RemoteKeys.MEDIA_PLAY)
        assertEquals(KeyEvent.KEYCODE_MEDIA_PAUSE, RemoteKeys.MEDIA_PAUSE)
        assertEquals(KeyEvent.KEYCODE_MEDIA_STOP, RemoteKeys.MEDIA_STOP)
        assertEquals(KeyEvent.KEYCODE_MEDIA_REWIND, RemoteKeys.MEDIA_REWIND)
        assertEquals(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, RemoteKeys.MEDIA_FAST_FORWARD)
        assertEquals(KeyEvent.KEYCODE_CHANNEL_UP, RemoteKeys.CHANNEL_UP)
        assertEquals(KeyEvent.KEYCODE_CHANNEL_DOWN, RemoteKeys.CHANNEL_DOWN)
        assertEquals(KeyEvent.KEYCODE_GUIDE, RemoteKeys.GUIDE)
        assertEquals(KeyEvent.KEYCODE_SEARCH, RemoteKeys.SEARCH)
    }

    @Test
    fun keyListsEqualTheirAndroidKeyCodesInOrder() {
        assertEquals(
            listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT),
            RemoteKeys.ARROWS,
        )
        assertEquals(
            listOf(
                KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_4,
                KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_9,
            ),
            RemoteKeys.DIGITS,
        )
        assertEquals(
            listOf(KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_PROG_GREEN, KeyEvent.KEYCODE_PROG_YELLOW, KeyEvent.KEYCODE_PROG_BLUE),
            RemoteKeys.COLOURS,
        )
    }
}
