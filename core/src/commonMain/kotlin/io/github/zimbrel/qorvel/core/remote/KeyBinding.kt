package io.github.zimbrel.qorvel.core.remote

/** One cell of a key table: a key code pressed with a gesture on a screen. */
data class KeyBinding(val context: RemoteContext, val keyCode: Int, val gesture: Gesture)
