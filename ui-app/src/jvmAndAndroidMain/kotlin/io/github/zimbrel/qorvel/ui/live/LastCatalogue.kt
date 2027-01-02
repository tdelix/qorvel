package io.github.zimbrel.qorvel.ui.live

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.zimbrel.qorvel.ui.AppData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The movies or the series, whichever tab the viewer chose last: where they share an entry of the menu, it opens on them. */
@Stable
class LastCatalogue(private val scope: CoroutineScope, private val load: suspend () -> MainEntry, private val save: suspend (MainEntry) -> Unit) {
    private var last by mutableStateOf<MainEntry?>(null)

    internal suspend fun read() {
        val kept = load()
        // Chosen while it was read.
        if (last == null) last = kept
    }

    /** The viewer chose the tab of [entry]. The menu is no such choice: touched before [read] ends, it would take the place of what was kept. */
    fun choose(entry: MainEntry) {
        if (!entry.isCatalogue || entry == last) return
        last = entry
        scope.launch { save(entry) }
    }

    /** Where a touch on [entry] of the menu leads, from [current]: one that both share leads where the viewer already is, else to the last one chosen. */
    fun behind(entry: MainEntry, current: MainEntry, isShared: Boolean): MainEntry = when {
        !isShared || entry != MainEntry.MOVIES -> entry
        current.isCatalogue -> current
        else -> last ?: entry
    }
}

/** That of this device. */
@Composable
fun rememberLastCatalogue(data: AppData): LastCatalogue {
    val scope = rememberCoroutineScope()
    val last = remember(data) { LastCatalogue(scope, data::lastCatalogue, data::keepLastCatalogue) }
    LaunchedEffect(last) { last.read() }
    return last
}
