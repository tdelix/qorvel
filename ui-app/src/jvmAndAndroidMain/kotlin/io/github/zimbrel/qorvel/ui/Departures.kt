package io.github.zimbrel.qorvel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** How many times the app was left for another one: counted, for one that comes back at once not to go unseen. */
val LocalDepartures = staticCompositionLocalOf<StateFlow<Int>> { MutableStateFlow(0) }

/** Does [action] each time the app is left: whoever comes back may not be the one who was there. */
@Composable
fun OnDeparture(action: () -> Unit) {
    val departures = LocalDepartures.current
    val latest by rememberUpdatedState(action)
    val before = remember(departures) { departures.value }
    LaunchedEffect(departures) { departures.collect { println("DBG dep $it before $before"); if (it != before) latest() } }
}
