package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.sync.StoppableExchange
import io.github.zimbrel.qorvel.core.vault.Confirmed
import io.github.zimbrel.qorvel.core.vault.FreshKeys
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import org.jetbrains.compose.resources.StringResource

/** These [Storages], none of which writes anything of the vault before [exchange] is over: it goes on after, with the new place or with the former one. */
fun Storages.aside(exchange: StoppableExchange): Storages = StoragesAside(this, exchange)

private class StoragesAside(private val storages: Storages, private val exchange: StoppableExchange) : Storages {
    override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>): PutOutcome =
        exchange.whileStopped { storages.connect(origin, code, words, seen, without) }

    override suspend fun connect(origin: String, code: String, keys: FreshKeys): PutOutcome = exchange.whileStopped { storages.connect(origin, code, keys) }

    override suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading =
        exchange.whileStopped { storages.find(origin, words, isInPlace) }.aside(exchange)

    override suspend fun meet(origin: String, code: String, isInPlace: Boolean): Meeting = exchange.whileStopped { storages.meet(origin, code, isInPlace) }.aside()

    /** It changes nothing of the vault. */
    override suspend fun originOf(qrCode: String) = storages.originOf(qrCode)

    override suspend fun scan(qrCode: String, isInPlace: Boolean): Meeting = exchange.whileStopped { storages.scan(qrCode, isInPlace) }.aside()

    private fun Meeting.aside() = when (this) {
        is Meeting.Met -> Meeting.Met(DeviceAside(device, exchange))
        is Meeting.Refused, is Meeting.NotThatCode -> this
    }

    override suspend fun showCode(isInPlace: Boolean): CodeShowing = when (val shown = exchange.whileStopped { storages.showCode(isInPlace) }) {
        is CodeShowing.Shown -> CodeShowing.Shown(shown.code.meeting { DeviceAside(it, exchange) })
        is CodeShowing.Refused -> shown
    }

    override val hosts get() = storages.hosts

    /** It changes nothing of the keyring by itself. */
    override suspend fun settleHost(host: String, isToLeave: Boolean) = storages.settleHost(host, isToLeave)
}

/** What was read, that is to be made one of this device by a vault of its own. */
fun FoundReading.aside(exchange: StoppableExchange) = when (this) {
    is FoundReading.Found -> FoundReading.Found(VaultAside(vault, exchange))
    is FoundReading.Refused -> this
}

private class VaultAside(private val found: FoundVault, private val exchange: StoppableExchange) : FoundVault by found {
    override suspend fun restore(without: Set<String>, confirmed: Confirmed, along: Set<String>, isInPlace: Boolean): RestoreOutcome = exchange.whileStopped { found.restore(without, confirmed, along, isInPlace) }
}

/** This code, whose device is what [of] makes of the one that comes. */
fun QrToRead.meeting(of: (OtherDevice) -> OtherDevice): QrToRead = CodeOf(this, of)

private class CodeOf(private val code: QrToRead, private val of: (OtherDevice) -> OtherDevice) : QrToRead by code {
    override suspend fun listen() = code.listen().given()

    override suspend fun meetAt(origin: String) = code.meetAt(origin).given()

    private fun CodeOutcome.given() = if (this is CodeOutcome.Met) CodeOutcome.Met(of(device)) else this
}

private class DeviceAside(private val device: OtherDevice, private val exchange: StoppableExchange) : OtherDevice by device {
    override suspend fun join(): StringResource? = exchange.whileStopped { device.join() }
}
