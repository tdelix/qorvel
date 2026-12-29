package io.github.zimbrel.qorvel.ui.vault

import io.github.zimbrel.qorvel.core.backup.AddedBy
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.vault.Confirmed
import io.github.zimbrel.qorvel.core.vault.FreshKeys
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import io.github.zimbrel.qorvel.core.vault.VaultMember
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.vault.wordsStartingWith
import io.github.zimbrel.qorvel.tv.vault.FoundReading
import io.github.zimbrel.qorvel.tv.vault.FoundVault
import io.github.zimbrel.qorvel.tv.vault.Meeting
import io.github.zimbrel.qorvel.tv.vault.Opening
import io.github.zimbrel.qorvel.tv.vault.OtherDevice
import io.github.zimbrel.qorvel.tv.vault.Storages
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.compose.resources.StringResource

/** A storage that is not there, with a vault that is not there either. Its words, its codes and its devices are fictive. */
internal class FakeStorages : Storages {
    val finds = mutableListOf<Pair<String, String>>()
    val connections = mutableListOf<List<String>>()
    val meetings = mutableListOf<Pair<String, String>>()
    var refusal: Opening? = null
    var noMeeting: StringResource? = null
    var devices = listOf(VaultDevice("a1", "Salon", "android-tv", AddedBy.Words), VaultDevice("b2", "Chambre", "fire-tv", AddedBy.Device("Salon")))
    var returning = emptySet<String>()
    var cut = emptySet<String>()
    var members = emptyList<VaultMember>()
    var from = DevicesFrom.STORAGE
    var confirmed: Confirmed? = null

    /** Has what is asked wait for it. */
    var gate: CompletableDeferred<Unit>? = null
    var without: Set<String>? = null
    var isInPlace: Boolean? = null
    var isClosed = false
    var outcome = RestoreOutcome.RESTORED
    var answer: String? = null

    override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>): PutOutcome {
        val shown = SeenDevices("v1", "1", VaultDevice("c3", "PC", "linux"), devices, members)
        if (devices.isNotEmpty() && seen != shown) return PutOutcome.DevicesToSee(shown)
        connections += listOf(origin, code, words)
        this.without = without
        return PutOutcome.Done
    }

    /** What comes of the vault that was just made, then that it is done. */
    val puts = ArrayDeque<PutOutcome>()

    override suspend fun connect(origin: String, code: String, keys: FreshKeys): PutOutcome {
        connections += listOf(origin, code)
        return puts.removeFirstOrNull() ?: PutOutcome.Done
    }

    override suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading {
        finds += origin to words
        gate?.await()
        refusal?.let { return FoundReading.Refused(it) }
        return FoundReading.Found(object : FoundVault {
            override val vault = "v1"
            override val devices = this@FakeStorages.devices
            override val members = this@FakeStorages.members
            override val from = this@FakeStorages.from
            override val returning = this@FakeStorages.returning
            override val cut = this@FakeStorages.cut

            override suspend fun restore(without: Set<String>, confirmed: Confirmed, along: Set<String>, isInPlace: Boolean): RestoreOutcome {
                this@FakeStorages.without = without
                this@FakeStorages.confirmed = confirmed
                this@FakeStorages.isInPlace = isInPlace
                return outcome
            }

            override fun close() {
                isClosed = true
            }
        })
    }

    override suspend fun meet(origin: String, code: String, isInPlace: Boolean): Meeting {
        meetings += origin to code
        gate?.await()
        noMeeting?.let { return Meeting.Refused(it) }
        return Meeting.Met(object : OtherDevice {
            override val code = "042917"

            override suspend fun join(): StringResource? {
                answer = "yes"
                return null
            }

            override suspend fun refuse() {
                answer = "no"
            }

            override fun close() {
                isClosed = true
            }
        })
    }

    override val hosts = MutableStateFlow(emptyList<VaultMember>())
    val settled = mutableListOf<Pair<String, Boolean>>()

    override suspend fun settleHost(host: String, isToLeave: Boolean) {
        settled += host to isToLeave
        hosts.value = hosts.value.filterNot { it.id == host }
    }

    companion object {
        /** One for each letter but the last ones, and nobody's. */
        val WORDS = ('a'..'z').mapNotNull { wordsStartingWith("$it").firstOrNull() }.let { found -> List(24) { found[it % found.size] } }
    }
}
