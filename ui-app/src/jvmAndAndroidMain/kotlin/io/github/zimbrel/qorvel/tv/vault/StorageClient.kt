package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.sync.AttachmentStorage
import io.github.zimbrel.qorvel.core.sync.JournalStorage
import io.github.zimbrel.qorvel.core.sync.SyncEngine
import io.github.zimbrel.qorvel.core.sync.whileInFront
import io.github.zimbrel.qorvel.core.vault.CreationStorage
import io.github.zimbrel.qorvel.core.vault.GuestStorage
import io.github.zimbrel.qorvel.core.vault.HostStorage
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.LocalNetwork
import io.github.zimbrel.qorvel.core.vault.RecoveryStorage
import io.github.zimbrel.qorvel.core.vault.StoragePlace
import io.github.zimbrel.qorvel.syncclient.HttpAttachmentStorage
import io.github.zimbrel.qorvel.syncclient.HttpHostStorage
import io.github.zimbrel.qorvel.syncclient.HttpJournalStorage
import io.github.zimbrel.qorvel.syncclient.HttpPairedStorage
import io.github.zimbrel.qorvel.syncclient.HttpRecoveryStorage
import io.github.zimbrel.qorvel.syncclient.HttpSyncStore
import io.github.zimbrel.qorvel.syncclient.StoragePace
import io.github.zimbrel.qorvel.syncclient.UdpLocalNetwork
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.time.toJavaDuration
import kotlinx.coroutines.flow.Flow
import kotlinx.io.IOException
import kotlinx.io.Sink
import okhttp3.OkHttpClient

/**
 * What talks to the storages of vaults over the client of the app, [okHttp]: one for all that asks something of them, made with the first request. A storage is no
 * provider: it has none of the limits and of the times that these are given. An address that is no storage is left alone by all that asks it, until the end of its time, told by [time], or
 * [networkChanges].
 */
class StorageClient(private val okHttp: OkHttpClient, private val networkChanges: Flow<Unit>, private val time: TimeSource = TimeSource.Monotonic) {
    private val patient by lazy { okHttp.newBuilder().readTimeout(LONGEST_SILENCE.toJavaDuration()).build() }
    private val client by lazy { HttpClient(OkHttp) { engine { preconfigured = patient } } }

    /** For an address that another device told: what answers there sends this one nowhere else. */
    private val straight by lazy {
        val leadingNowhere = patient.newBuilder().followRedirects(false).followSslRedirects(false).build()
        HttpClient(OkHttp) {
            followRedirects = false
            engine { preconfigured = leadingNowhere }
        }
    }

    private val paces = ConcurrentHashMap<String, StoragePace>()

    private fun paceAt(origin: String) = paces.getOrPut(origin) { StoragePace(time) }

    fun creationAt(origin: String): CreationStorage = HttpRecoveryStorage(client, origin, pace = paceAt(origin))

    fun recoveryAt(origin: String): RecoveryStorage = HttpRecoveryStorage(client, origin, pace = paceAt(origin))

    fun guestAt(origin: String): GuestStorage = HttpPairedStorage(client, origin, paceAt(origin))

    /** The same at an [origin] that came with a QR code. */
    fun toldGuestAt(origin: String): GuestStorage = HttpPairedStorage(straight, origin, paceAt(origin))

    /** What tells a device that shows a QR code where the storage is. [mayUse]: whether the system lets the app reach the devices of the home. */
    fun localNetwork(mayUse: () -> Boolean = { true }): LocalNetwork = UdpLocalNetwork(mayUse)

    /** What a device of the vault at [place] asks to add another one. */
    fun hostAt(place: StoragePlace): HostStorage = HttpHostStorage(client, place.origin, place.vault, place.deviceToken, paceAt(place.origin))

    internal fun storeAt(place: StoragePlace) = HttpSyncStore(client, place.origin, place.vault, place.deviceToken, pace = paceAt(place.origin))

    fun journalAt(place: StoragePlace): JournalStorage = HttpJournalStorage(client, place.origin, place.vault, place.deviceToken, pace = paceAt(place.origin))

    /** Has [engine] ask its storage at once each time that this device is on another network. */
    suspend fun askAgainOnAnotherNetwork(engine: SyncEngine) = networkChanges.collect {
        paces.values.forEach(StoragePace::askAgain)
        engine.askAgain()
    }
}

/** The files that the storage of [household] keeps, asked for while the app is [inFront] alone. Nothing is made before the first of them. */
fun attachmentsOf(household: suspend () -> HouseholdVault, storages: StorageClient, inFront: Flow<Boolean>): AttachmentStorage {
    suspend fun stored(): AttachmentStorage {
        val place = household().place() ?: throw IOException("no storage")
        return HttpAttachmentStorage(storages.storeAt(place))
    }
    return object : AttachmentStorage {
        override suspend fun put(id: String, sealed: ByteArray) = stored().put(id, sealed)

        override suspend fun read(id: String, to: Sink, most: Long): Boolean = stored().read(id, to, most)

        override suspend fun keyring(): ByteArray = stored().keyring()
    }.whileInFront(inFront)
}

/** The storage is heard from every 25 s while its announcements are listened to: past the 10 s of OkHttp, they would be cut all the time. */
private val LONGEST_SILENCE = 90.seconds
