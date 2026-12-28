package io.github.zimbrel.qorvel.mobile

import android.content.res.Configuration
import android.text.TextUtils
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.util.Consumer
import io.github.zimbrel.qorvel.tv.ui.theme.ChosenColors
import io.github.zimbrel.qorvel.ui.UiAppTheme
import io.github.zimbrel.qorvel.ui.ViewerLanguage

/**
 * Shows [content] as the profile in use chose it, in its colours and its language. Another one is there at once: the activity is not made
 * again, so what plays goes on. Android 13 has a language of its own for an app, which all its profiles would share: it is not used.
 */
@Composable
internal fun LookOfTheViewer(graph: MobileGraph, activity: ComponentActivity, content: @Composable () -> Unit) {
    val profile = graph.data.viewers.current.collectAsState().value?.profile
    val device = LocalConfiguration.current
    val direction = LocalLayoutDirection.current
    // The process is back in the language of the device with each configuration, whatever changed in it: this is composed again, before the rest.
    var configurations by remember { mutableIntStateOf(0) }
    DisposableEffect(activity) {
        val changed = Consumer<Configuration> { configurations++ }
        activity.addOnConfigurationChangedListener(changed)
        onDispose { activity.removeOnConfigurationChangedListener(changed) }
    }
    UiAppTheme(ChosenColors.of(profile?.accent, profile?.background)) {
        ViewerLanguage(profile?.uiLanguage, List(device.locales.size()) { device.locales[it] }, turns = { configurations }) { locale ->
            val isOwn = locale == device.locales[0]
            CompositionLocalProvider(
                LocalConfiguration provides if (isOwn) device else remember(device, locale) { Configuration(device).apply { setLocale(locale) } },
                LocalLayoutDirection provides when {
                    isOwn -> direction
                    TextUtils.getLayoutDirectionFromLocale(locale) == View.LAYOUT_DIRECTION_RTL -> LayoutDirection.Rtl
                    else -> LayoutDirection.Ltr
                },
            ) { DeviceFormats(graph.inFront, content) }
        }
    }
}
