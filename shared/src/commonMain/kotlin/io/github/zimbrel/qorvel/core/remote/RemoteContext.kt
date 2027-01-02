package io.github.zimbrel.qorvel.core.remote

/**
 * A screen state with its own key table.
 * [id] is the name of the context in an exported mapping; both the entry name and [id] are stable keys:
 * never rename an entry nor change an id; add new ones last.
 * A key free in a context is looked up in its [parent], then in the global setting.
 */
enum class RemoteContext(val id: String, val parent: RemoteContext? = null) {
    LIVE("live"),
    LIVE_OVERLAY("live.overlay", parent = LIVE),
    LIVE_CHANNELS("live.channels"),
    GUIDE("guide"),
    BROWSE("browse"),
    VOD_BROWSE("vod.browse", parent = BROWSE),
    VOD_PLAYER("vod.player"),
    MULTIVIEW("multiview"),
    SETTINGS("settings"),

    /** Time-shifted live, a replay: plays like vod.player, but Back returns to live, and the keys a player has no use for are those of [LIVE]. */
    LIVE_TIMESHIFT("live.timeshift", parent = VOD_PLAYER),
}
