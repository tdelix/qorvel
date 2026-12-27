package io.github.zimbrel.qorvel.tv.channels

import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel

/** The number of the channel for a screen to show, null where the profile wants none. */
internal fun EffectiveChannel.shownNumber(showsNumbers: Boolean): Int? = number.takeIf { showsNumbers }

/** The name of the channel, after its number and [separator] where the profile wants it. */
internal fun EffectiveChannel.shownTitle(showsNumbers: Boolean, separator: String): String = if (showsNumbers) "$number$separator$name" else name
