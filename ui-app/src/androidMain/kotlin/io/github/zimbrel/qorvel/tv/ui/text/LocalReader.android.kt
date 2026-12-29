package io.github.zimbrel.qorvel.tv.ui.text

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalWithComputedDefaultOf
import androidx.compose.ui.platform.LocalConfiguration
import java.util.Locale

actual val LocalReader: ProvidableCompositionLocal<Locale> = compositionLocalWithComputedDefaultOf { LocalConfiguration.currentValue.locales[0] }
