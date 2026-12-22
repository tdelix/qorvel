package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail
import kotlin.time.Duration.Companion.minutes
import kotlin.time.measureTime

class TwinMeasureTest : SyncBench() {
    private lateinit var kept: String
    private lateinit var gone: String
    private lateinit var profile: String

    @Test
    fun measured() = test(before = {
        tv.profiles.ensureDefault()
        profile = tv.profiles.current().id
        val account = SourceSecrets.Xtream("fictive-user", "fictive-pass")
        kept = tv.registry.add("One", SourceAddress("panel.example.invalid"), account)
        clock.instant += 1.minutes
        gone = tv.registry.add("Two", SourceAddress("panel.example.invalid"), account)
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        listOf(kept, gone).forEach { id ->
            tv.sql("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 20000) INSERT INTO channel(source_id, key, name, provider_stream_id, sort_order, adult) SELECT '$id', 'c' || i, 'Fictive ' || i, i, i, 0 FROM n")
        }
        val editor = tv.editor.profile(profile)
        fun some(from: Int, count: Int) = (from until from + count).map { Delivered(Channel(gone, "c$it"), "Fictive $it") }
        editor.hide(some(1, 5_000), emptyList()).issued()
        some(6_000, 300).forEach { editor.addFavourite(it).issued() }
        some(7_000, 1_000).forEach { editor.correctChannel(it, GroupCorrection.Name("Mine ${it.name}"))!!.issued() }
        repeat(200) { tv.history.add(profile, Channel(gone, "c$it"), 1.minutes) }
        clock.instant += 1.minutes
    }) {
        val said = mutableListOf<String>()
        fun say(what: String, time: kotlin.time.Duration) { said += "$what ${time.inWholeMilliseconds} ms" }
        repeat(2) { tv.lists.compute(profile) }
        say("publication", measureTime { open(tv) })
        say("reception", measureTime { open(phone) })
        repeat(2) { exchange() }
        val store = TwinStore(tv.database, tv.secrets, tv.registry, tv.rows, tv.profiles, EpgMatchStore(tv.database, io), tv.hlc, DeviceSettingStore(tv.database, clock), io)
        say("proposed", measureTime { assertEquals(1, store.proposed().filterIsInstance<TwinSources>().size) })
        say("merge", measureTime { assertEquals(TwinMerge.DONE, store.merge(TwinSources(kept, gone))) })
        say("list", measureTime { tv.lists.compute(profile) })
        say("publication of the merge", measureTime { open(tv) })
        say("reception of the merge", measureTime { open(phone) })
        fail("MEASURED " + said.joinToString("; "))
    }
}
