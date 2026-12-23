package io.github.zimbrel.qorvel.tv.ui.text

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalWithComputedDefaultOf
import java.util.Locale

actual val LocalReader: ProvidableCompositionLocal<Locale> = compositionLocalWithComputedDefaultOf { Locale.getDefault() }
