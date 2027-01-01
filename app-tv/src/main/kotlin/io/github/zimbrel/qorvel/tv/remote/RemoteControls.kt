package io.github.zimbrel.qorvel.tv.remote

import androidx.compose.runtime.staticCompositionLocalOf
import io.github.zimbrel.qorvel.core.remote.MappingImport
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.core.remote.RemoteStore

/** The remote of this device: what its keys do, and how long its gestures last. */
data class RemoteControls(val mapping: RemoteMapping = DefaultMapping, val timing: GestureTiming = GestureTiming())

/** The remote in use, for every screen that declares its context; the defaults without one. */
val LocalRemoteControls = staticCompositionLocalOf { RemoteControls() }

internal fun RemoteStore.controls() = RemoteControls(
    when (val stored = mapping()) {
        is MappingImport.Accepted -> stored.mapping
        is MappingImport.Refused, null -> DefaultMapping
    },
    GestureTiming(doubleTapMillis = doublePressMillis()),
)

/** Only what [changed] from [former]: a mapping that could not be read stays stored until there is another one. */
internal fun RemoteStore.save(changed: RemoteControls, former: RemoteControls) {
    if (changed.mapping !== former.mapping) save(changed.mapping)
    if (changed.timing != former.timing) saveDoublePress(changed.timing.doubleTapMillis)
}
