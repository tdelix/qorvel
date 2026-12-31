package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.resume.mayStillPlayElsewhere
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.DEVICE
import io.github.zimbrel.qorvel.core.sync.rig.makeVaultOn
import io.github.zimbrel.qorvel.syncclient.HttpJournalStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

/** What a tablet stops reaches the television through the real server, while the page of the movie and that of the series show. Fictive values only. */
internal class ResumeOnServerTest : WordsOnServer() {
    @Test
    fun whatTheTabletStopsShowsOnTheTelevisionWithItsName() = run {
        val tv = device(DEVICE, "Living room")
        tv.profiles.ensureDefault()
        val viewer = tv.profiles.current().id
        val source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        // Not told to the others before its list came once.
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        val made = tv.makeVaultOn(client, base)
        val ofTv = HttpJournalStorage(client, base, made.vault, made.deviceToken)
        settle(tv, ofTv)
        val tablet = tablet()
        val ofTablet = HttpJournalStorage(client, base, made.vault, assertIs<JoinOutcome.Done>(read(tablet, made.words).joinWithout()).deviceToken)
        settle(tablet, ofTablet)
        settle(tv, ofTv)

        val pages = async {
            combine(tv.movies.follow(viewer, source, "m/1"), tv.episodes.ofSeries(viewer, source, "s/1")) { movie, episodes -> listOfNotNull(movie, episodes["e/3"]) }.first { it.size == 2 }
        }
        settle(tablet, ofTablet)
        tablet.movies.write(viewer, source, "m/1", 2_530_000, 7_200_000)
        tablet.episodes.write(viewer, source, "s/1", "e/3", 760_000, 2_400_000)
        settle(tablet, ofTablet)
        settle(tv, ofTv)
        val shown = pages.await()
        assertEquals(listOf(2_530_000L to "Bedroom", 760_000L to "Bedroom"), shown.map { it.positionMs to it.stoppedOn })
        assertEquals(listOf(true, true), shown.map { it.mayStillPlayElsewhere(clock.now().toEpochMilliseconds()) })
        assertEquals("e/3", tv.episodes.last(viewer, source, "s/1"))
    }
}
