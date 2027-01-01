package io.github.zimbrel.qorvel.core.remote

/**
 * The guard of the remote mapping: in browse, vod.browse and guide the arrows, OK and Back stay the standard
 * navigation, and settings is not remappable at all, so a mapping can never lock the user in. In the channel list the
 * short presses of those keys stay too: they are the way to the settings, where the remote is reset.
 * Arrows and Back are protected for every gesture (a long press would break key repeat, a double
 * press would delay Back); OK only short and double, since long OK opens the menus.
 * A long Back is protected everywhere: it goes back to live from any screen, and asks from live whether to leave the app, a way
 * out that no setting takes away.
 */
object NavigationGuard {

    private val navigationContexts = setOf(RemoteContext.BROWSE, RemoteContext.VOD_BROWSE, RemoteContext.GUIDE)

    private val arrowsAndBack = RemoteKeys.ARROWS.toSet() + RemoteKeys.BACK

    /** True when [binding] keeps its default whatever the user's overrides or global setting. */
    fun isProtected(binding: KeyBinding): Boolean = when {
        binding.keyCode == RemoteKeys.BACK && binding.gesture == Gesture.LONG -> true
        else -> isProtectedIn(binding)
    }

    private fun isProtectedIn(binding: KeyBinding): Boolean = when (binding.context) {
        RemoteContext.SETTINGS -> true
        in navigationContexts -> binding.keyCode in arrowsAndBack ||
            (binding.keyCode == RemoteKeys.DPAD_CENTER && binding.gesture != Gesture.LONG)
        RemoteContext.LIVE_CHANNELS -> binding.gesture == Gesture.SHORT && (binding.keyCode in arrowsAndBack || binding.keyCode == RemoteKeys.DPAD_CENTER)
        else -> false
    }

    fun allows(binding: KeyBinding): Boolean = !isProtected(binding)
}
