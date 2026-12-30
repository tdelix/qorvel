package io.github.zimbrel.qorvel.ui.live

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_play_libvlc
import io.github.zimbrel.qorvel.resources.menu_engine_automatic
import io.github.zimbrel.qorvel.resources.menu_engine_libvlc
import io.github.zimbrel.qorvel.resources.menu_engine_media3
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun engineName(engine: EngineChoice): String = stringResource(
    when (engine) {
        EngineChoice.AUTOMATIC -> Res.string.menu_engine_automatic
        EngineChoice.MEDIA3 -> Res.string.menu_engine_media3
        EngineChoice.LIBVLC -> Res.string.menu_engine_libvlc
    },
)

/** Over a channel Media3 cannot read. The text of the TV speaks of the OK key. */
@Composable
internal fun playWithLibVlc(): String = stringResource(Res.string.live_play_libvlc)
