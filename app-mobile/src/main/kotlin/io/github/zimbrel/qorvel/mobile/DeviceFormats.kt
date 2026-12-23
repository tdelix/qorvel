package io.github.zimbrel.qorvel.mobile

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.StateFlow

@Composable
fun DeviceFormats(inFront: StateFlow<Boolean>, content: @Composable () -> Unit) = content()
