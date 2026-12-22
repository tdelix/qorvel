package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.organize_gone_deleted
import io.github.zimbrel.qorvel.resources.organize_shown_again
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.organize.HiddenItems
import io.github.zimbrel.qorvel.tv.organize.HiddenItemsPanel
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.spoken
import io.github.zimbrel.qorvel.tv.organize.title

/** What the profile hid, over the settings, as over the list: OK shows the selected one again. From a child's profile the PIN is asked for once. */
@Composable
internal fun HiddenItemsSetting(hidden: List<HiddenItem>, organizer: ListOrganizer, level: RenderLevel, heightScale: Float, notice: ListNotice, onClose: () -> Unit, modifier: Modifier) {
    val write = rememberGestures(organizer, notice)
    SettingPanel(
        hidden, id = { it.item }, notice,
        onOk = { item -> write(OrganizeGesture.Show(item.item), Said(if (item.isGone) Res.string.organize_gone_deleted else Res.string.organize_shown_again) { listOf(item.title()) }) },
        onClose,
        spoken = { HiddenItems(hidden, it).spoken() },
    ) { HiddenItemsPanel(HiddenItems(hidden, it), level, heightScale, modifier.width(440.dp)) }
}
