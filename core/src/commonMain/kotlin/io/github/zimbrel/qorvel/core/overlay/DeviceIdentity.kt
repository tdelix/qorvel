package io.github.zimbrel.qorvel.core.overlay

import kotlin.concurrent.Volatile

/**
 * What names this device among the others: its [id], that of [DeviceIdStore]. One object for the whole app, as it changes once: when the device lost the
 * keys that the vault knows it by, it goes back there as another one, and signs and dates as that one from then on.
 */
class DeviceIdentity(id: String) {
    @Volatile
    var id: String = id
        internal set
}
