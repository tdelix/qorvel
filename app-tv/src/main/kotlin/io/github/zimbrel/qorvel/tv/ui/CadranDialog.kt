package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import io.github.zimbrel.qorvel.tv.remote.TouchedThrough
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius

/**
 * [content] over the screen, which keeps none of the keys meanwhile; [modifier] places it. It scrolls where large texts need more room.
 *
 * @param isDimmed whether the screen under it is darkened: not when it is to be looked at.
 */
@Composable
internal fun CadranDialog(onBack: () -> Unit, modifier: Modifier = Modifier, isDimmed: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    // A window starts again from the language of the device, whatever the one chosen.
    val configuration = LocalConfiguration.current
    InDeviceDensity {
        Dialog(onBack, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            if (!isDimmed) SideEffect { window?.setDimAmount(0f) }
            TouchedThrough(window)
            CompositionLocalProvider(LocalConfiguration provides configuration) {
                ReducedByMargin {
                    Surface(
                        modifier = Modifier.inScreenMargin().then(modifier).width(DIALOG_WIDTH),
                        shape = RoundedCornerShape(CadranRadius.Card),
                        colors = SurfaceDefaults.colors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                    ) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
                    }
                }
            }
        }
    }
}

private val DIALOG_WIDTH = 480.dp
