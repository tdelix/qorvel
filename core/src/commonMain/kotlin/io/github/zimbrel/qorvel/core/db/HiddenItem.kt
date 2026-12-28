package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.overlay.ListItem

/**
 * What a profile hid, as it is listed.
 *
 * @property name what it is called, or was last; null for a country and for a theme, which the app names, and for a channel that may have been an
 *   adult one, while they are locked.
 * @property isGone a channel its source has not had for so long that nothing is left of it but this.
 * @property qualities how many qualities of one channel [item] stands for: showing it again shows them all.
 */
data class HiddenItem(val item: ListItem, val name: String? = null, val isGone: Boolean = false, val qualities: Int = 1)
