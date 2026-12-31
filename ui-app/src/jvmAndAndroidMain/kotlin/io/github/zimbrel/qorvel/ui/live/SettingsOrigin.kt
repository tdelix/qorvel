package io.github.zimbrel.qorvel.ui.live

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState

/**
 * Keeps in [origin] where the settings are opened from while no channel [plays], as from the movies, whose catalogue stopped it: Back from the settings leads there
 * again. The TV would open a channel by itself, which nobody asked for. Null where Back leads to the TV as from anywhere.
 */
@Composable
fun KeepSettingsOrigin(origin: MutableState<MainEntry?>, entry: MainEntry, plays: Boolean) = LaunchedEffect(origin, entry, plays) {
    if (entry != MainEntry.SETTINGS) origin.value = entry.takeIf { it != MainEntry.TV && !plays }
}
