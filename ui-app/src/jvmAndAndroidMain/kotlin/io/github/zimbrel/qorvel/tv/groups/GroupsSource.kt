package io.github.zimbrel.qorvel.tv.groups

import io.github.zimbrel.qorvel.core.db.ChannelOrigins
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.GroupCorrections
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup

/**
 * What the screen of the groups takes from the app, the channels aside.
 *
 * @param mode how the profile in use last looked at them.
 * @param chooseMode keeps another one for the list of the source it is given, null for one of them all, whatever becomes of the screen.
 * @param origins what tells the country and the theme of each channel, now.
 * @param corrections what the household gave a group of a provider, null when it cannot be read.
 */
class GroupsSource(
    val mode: suspend () -> GroupMode,
    val chooseMode: (GroupMode, from: String?) -> Unit,
    val origins: suspend () -> Map<Channel, ChannelOrigins>,
    val corrections: suspend (ProviderGroup) -> GroupCorrections?,
) {
    companion object {
        val NONE = GroupsSource({ GroupMode.COUNTRY }, { _, _ -> }, { emptyMap() }, { null })
    }
}
