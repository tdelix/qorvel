package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.KeptStorage
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.sync.DEVICE
import io.github.zimbrel.qorvel.core.sync.PHONE
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.VaultExchange
import io.github.zimbrel.qorvel.core.sync.rig.makeVaultOn
import io.github.zimbrel.qorvel.syncclient.HttpJournalStorage
import io.github.zimbrel.qorvel.syncclient.HttpSyncStore
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import io.ktor.http.HttpHeaders
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A device that the real server knows no more, and that takes its place again without the app being started again. Fictive words and tokens only. */
internal class NewPlaceExchangeTest : WordsOnServer() {
    @Test
    fun aRefusedDeviceIsUpToDateOnceItHasItsNewPlace() = run {
        val tokens = CopyOnWriteArrayList<String>()
        val tv = device(DEVICE, "Living room")
        val made = tv.makeVaultOn(client, base)
        tv.household.keepingStorage(KeptStorage(base, made.deviceToken), tv.device) { true }
        tv.name("one", "One")
        val phone = device(PHONE, "Phone")
        val token = assertIs<JoinOutcome.Done>(read(phone, made.words).use { it.join(DeviceDescription("Phone", "android"), emptySet()) }).deviceToken
        HttpSyncStore(client, base, made.vault, token).dropDevice(tv.household.deviceName)

        val exchange = VaultExchange({ tv.household }, MutableStateFlow(true), { _, place -> tv.engine(HttpJournalStorage(client, place.origin, place.vault, place.deviceToken)) })
        val app = launch { exchange.follow() }
        exchange.state.first { it == SyncState.REFUSED }
        val former = tv.household.storage()!!.deviceToken

        exchange.whileStopped {
            assertIs<JoinOutcome.Done>(read(tv, made.words, isInPlace = true).use { it.join(DeviceDescription("Living room", "android-tv"), emptySet()) })
            client.plugin(HttpSend).intercept { request ->
                tokens += request.headers[HttpHeaders.Authorization].orEmpty()
                execute(request)
            }
        }
        exchange.state.first { it == SyncState.UP_TO_DATE }
        val now = tv.household.storage()!!.deviceToken
        assertNotEquals(former, now)
        assertTrue(tokens.isNotEmpty() && tokens.all { now in it && former !in it })
        assertEquals(emptySet(), tv.waiting())

        settle(phone, HttpJournalStorage(client, base, made.vault, token))
        assertEquals(OverlayValue.Text("One"), phone.nameOf("one"))
        phone.name("two", "Two")
        settle(phone, HttpJournalStorage(client, base, made.vault, token))
        while (tv.nameOf("two") == null) delay(50)
        app.cancelAndJoin()
    }
}
