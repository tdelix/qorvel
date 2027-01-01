package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember

/** Whether the user is being told of [twins], which false ends. It begins where it [mayBegin] alone, and ends by itself once there are none. */
@Composable
fun rememberTwinsToTell(twins: HouseholdTwins, mayBegin: Boolean): MutableState<Boolean> {
    val isTelling = remember(twins) { mutableStateOf(false) }
    if (mayBegin || isTelling.value) LaunchedEffect(twins) { twins.toTell.collect { isTelling.value = it } }
    if (isTelling.value) LaunchedEffect(twins) { twins.told() }
    return isTelling
}
