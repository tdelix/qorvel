package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.sync.StoppableExchange
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import org.jetbrains.compose.resources.StringResource

/** These [Storages], none of which writes anything of the vault before [exchange] is over: it goes on after, with the new place or with the former one. */
internal fun Storages.aside(exchange: StoppableExchange): Storages = StoragesAside(this, exchange)

/** The same for a vault that is taken back from a backup. */
internal fun Restores.aside(exchange: StoppableExchange): Restores = RestoresAside(this, exchange)

private class StoragesAside(private val storages: Storages, private val exchange: StoppableExchange) : Storages {
    override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>): PutOutcome =
        exchange.whileStopped { storages.connect(origin, code, words, seen, without) }

    override suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading =
        exchange.whileStopped { storages.find(origin, words, isInPlace) }.aside(exchange)

    override suspend fun meet(origin: String, code: String, isInPlace: Boolean): Meeting =
        when (val meeting = exchange.whileStopped { storages.meet(origin, code, isInPlace) }) {
            is Meeting.Met -> Meeting.Met(DeviceAside(meeting.device, exchange))
            is Meeting.Refused -> meeting
        }
}

private class RestoresAside(private val restores: Restores, private val exchange: StoppableExchange) : Restores by restores {
    override suspend fun read(name: String, words: String): FoundReading = restores.read(name, words).aside(exchange)
}

private fun FoundReading.aside(exchange: StoppableExchange) = when (this) {
    is FoundReading.Found -> FoundReading.Found(VaultAside(vault, exchange))
    is FoundReading.Refused -> this
}

private class VaultAside(private val found: FoundVault, private val exchange: StoppableExchange) : FoundVault by found {
    override suspend fun restore(without: Set<String>, isInPlace: Boolean): RestoreOutcome = exchange.whileStopped { found.restore(without, isInPlace) }
}

private class DeviceAside(private val device: OtherDevice, private val exchange: StoppableExchange) : OtherDevice by device {
    override suspend fun join(): StringResource? = exchange.whileStopped { device.join() }
}
