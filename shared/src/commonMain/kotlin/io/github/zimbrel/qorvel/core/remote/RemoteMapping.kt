package io.github.zimbrel.qorvel.core.remote

/**
 * Resolves a key to an action, from the context up through its parents:
 * at each level the user's override, then the default; the [global] setting comes last.
 * Over a replay, a key that its bar has no use for does what it does over the live, unless it was set for a replay or for a movie.
 * A key protected by [NavigationGuard] only ever resolves to its default.
 * Device-specific and never synchronised.
 *
 * @throws IllegalArgumentException when an override is refused by [NavigationGuard]: a stored
 *   mapping is read through `RemoteMappingFile.restore`, which drops such overrides first.
 */
class RemoteMapping(
    val overrides: Map<KeyBinding, RemoteAction> = emptyMap(),
    val global: Map<KeyPress, RemoteAction> = emptyMap(),
) {

    init {
        overrides.keys.firstOrNull { !NavigationGuard.allows(it) }?.let {
            throw IllegalArgumentException(
                "key ${it.keyCode} (${it.gesture}) cannot be remapped in ${it.context.id}: it keeps the standard navigation",
            )
        }
    }

    /** This mapping with [action] on [binding], or what it was by default when null. */
    fun with(binding: KeyBinding, action: RemoteAction?): RemoteMapping = RemoteMapping(overrides.with(binding, action), global)

    /** The same for the global setting, which has no default. */
    fun withGlobal(press: KeyPress, action: RemoteAction?): RemoteMapping = RemoteMapping(overrides, global.with(press, action))

    private fun <K> Map<K, RemoteAction>.with(key: K, action: RemoteAction?) = if (action == null) this - key else this + (key to action)

    /**
     * The action bound to [keyCode] pressed with [gesture] on [context]. Null when nothing binds
     * the key, [RemoteAction.NONE] when an override silenced it: both mean do nothing.
     * [RemoteAction.NAVIGATE] leaves the key to the screen's own handling.
     */
    fun actionFor(context: RemoteContext, keyCode: Int, gesture: Gesture): RemoteAction? {
        val chain = generateSequence(context) { it.parent }.map { KeyBinding(it, keyCode, gesture) }
        if (NavigationGuard.isProtected(KeyBinding(context, keyCode, gesture))) {
            return chain.firstNotNullOfOrNull { DefaultRemoteTable.bindings[it] } ?: RemoteAction.NAVIGATE
        }
        // The defaults of a movie are left out: the next episode is not that of a replay.
        if (context == RemoteContext.LIVE_TIMESHIFT && keyCode !in KEYS_OF_A_REPLAY) {
            val live = KeyBinding(RemoteContext.LIVE, keyCode, gesture)
            return chain.firstNotNullOfOrNull(overrides::get) ?: overrides[live] ?: DefaultRemoteTable.bindings[live] ?: global[KeyPress(keyCode, gesture)]
        }
        return chain.firstNotNullOfOrNull { overrides[it] ?: DefaultRemoteTable.bindings[it] }
            ?: global[KeyPress(keyCode, gesture)]
    }
}

/** What moves in a replay and in its bar, pauses it or leaves it: the others keep what they do over the live it takes the place of. */
private val KEYS_OF_A_REPLAY = (RemoteKeys.ARROWS + RemoteKeys.DPAD_CENTER + RemoteKeys.BACK + RemoteKeys.DIGITS).toSet() + setOf(
    RemoteKeys.MEDIA_PLAY_PAUSE, RemoteKeys.MEDIA_PLAY, RemoteKeys.MEDIA_PAUSE, RemoteKeys.MEDIA_STOP, RemoteKeys.MEDIA_REWIND, RemoteKeys.MEDIA_FAST_FORWARD,
)

/** What a key may do on the picture that opens a screen where the standard navigation keeps its keys. */
private val WAYS_OUT_OF_LIVE = setOf(
    RemoteAction.CHANNEL_LIST,
    RemoteAction.HIDE_OVERLAY_OR_CHANNEL_LIST,
    RemoteAction.GUIDE,
    RemoteAction.MINI_GUIDE,
    RemoteAction.SEARCH,
    RemoteAction.EXIT,
)

/**
 * Whether a key of this mapping leads from the picture to a screen with the standard navigation, as the settings are one from the list. A
 * mapping with none would leave a viewer locked in a channel that opens by itself.
 */
fun RemoteMapping.leadsOutOfLive(): Boolean {
    val keys = (DefaultRemoteTable.bindings.keys.map { it.keyCode } + overrides.keys.map { it.keyCode } + global.keys.map { it.keyCode }).toSet()
    return keys.any { key -> Gesture.entries.any { actionFor(RemoteContext.LIVE, key, it) in WAYS_OUT_OF_LIVE } }
}
