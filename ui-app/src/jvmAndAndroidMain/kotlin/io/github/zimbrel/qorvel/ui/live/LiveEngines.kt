package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.device.EngineChoice
import kotlinx.coroutines.flow.Flow

/**
 * What reads the channels, where there are two engines.
 *
 * @param engineOf what is to read a channel, now and each time it changes: what plays is then closed, and opened again with the other one.
 * @param useLibVlc has libVLC read a channel from now on, once the viewer accepted it over one that Media3 cannot read.
 */
class LiveEngines<C : Any>(val engineOf: (C) -> Flow<EngineChoice>, val useLibVlc: (C) -> Unit)
