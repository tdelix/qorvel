package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.InSource
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayRows
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.latestAdditionsOf
import io.github.zimbrel.qorvel.core.overlay.partsOf
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What a profile says for one source alone, and what a parent answered of the sources of a child: what becomes of them when these are merged or deleted. */
class SourcePartsTest : SyncBench() {
    private lateinit var stays: String
    private lateinit var goes: String
    private lateinit var adult: String
    private lateinit var twin: String
    private lateinit var child: String

    private fun twins(device: JournalBench) = device.run {
        TwinStore(database, secrets, registry, rows, profiles, EpgMatchStore(database, io), hlc, guard, DeviceSettingStore(database, clock), io)
    }

    private suspend fun JournalBench.add(name: String): String {
        val source = registry.add(name, SourceAddress("panel.example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        sql("UPDATE source SET last_refreshed_at = 1")
        clock.instant += 1.minutes
        return source
    }

    /** Each device has a source of the same account and the profile of its first launch, the television a child's as well. Both know all of it. */
    private fun filled(body: suspend () -> Unit) = test(before = {
        tv.profiles.ensureDefault()
        stays = tv.add("Living room")
        adult = tv.profiles.current().id
        child = tv.profiles.createChild("Zoé", tv.pins.secretOf(Pin.of("1234")!!))!!
        clock.instant += 1.minutes
        phone.profiles.ensureDefault()
        goes = phone.add("Mine")
        twin = phone.profiles.all().single().id
        clock.instant += 1.days
    }) {
        exchange()
        clock.instant += 1.seconds
        body()
    }

    private fun JournalBench.at(counter: Int = 0) = Hlc(clock.instant.toEpochMilliseconds(), counter, device)

    private fun valueOf(value: Any?): OverlayValue = when (value) {
        null -> OverlayValue.Cleared
        is Int -> OverlayValue.Integer(value.toLong())
        else -> OverlayValue.Text(value as String)
    }

    private fun JournalBench.write(record: String, field: String, value: Any?, at: Hlc = at()) =
        database.transaction { OverlayRows(database).keepFields(listOf(OverlayField(record, field, valueOf(value), at)), isOwn = true) }

    private fun JournalBench.put(record: String, element: String, at: Hlc = at()) =
        database.transaction { OverlayRows(database).keepEntries(listOf(OverlaySetEntry(record, element, at, null)), isOwn = true) }

    /** The rows whose record or field [text] is in, with their values. */
    private fun JournalBench.said(text: String): Set<String> =
        texts("SELECT record_id || ' ' || field || ' ' || coalesce(value_text, value_integer, '-') FROM overlay_field WHERE instr(record_id || ' ' || field, '$text') > 0").toSet()

    private fun JournalBench.elements(record: String): Set<String> = texts("SELECT element FROM overlay_set WHERE record_id = '$record' AND removed_at IS NULL").toSet()

    private fun JournalBench.answers(): Set<String> =
        texts("SELECT record_id || ' ' || field || ' ' || coalesce(value_text, value_integer, '-') || ' ' || hlc_time || ' ' || hlc_counter || ' ' || device_id FROM overlay_field WHERE instr(record_id, 'child_sources/') = 1").toSet()

    private fun JournalBench.answerAll() {
        write("child_sources/$child", "sources_set", "$goes/$stays", ZERO)
        write("child_sources/$child", "allowed/$goes", 0)
        write("child_sources/$child", "allowed/$stays", 1)
        write("child_sources/$twin", "allowed/$goes", 0)
    }

    private suspend fun converge() {
        exchange()
        assertSame()
    }

    private fun JournalBench.sayOf(source: String, profile: String) {
        write("layout/$profile", "ranking/$source", "theme")
        write("layout/$profile", "group_mode/$source", "global")
        write("order/$profile/groups", "source_country/$source/BE", "k")
        write("order/$profile/groups", "source_country_theme/$source/BE/sport", "m")
        write("personal_group/$profile/G", "name", "Mine")
        write("personal_group/$profile/G", "name/$source", "Mine there")
        write("personal_group/$profile/G", "position/$source", "p")
        write("personal_group/$profile/G", "shown_in/$source", 1)
        put("hidden/$profile", "source_country/$source/BE")
        put("hidden/$profile", "source_country_theme/$source/BE/sport")
        put("hidden/$profile", "shown_theme/$source/news")
    }

    private fun partsOf(source: String, profile: String) = setOf(
        "layout/$profile ranking/$source theme",
        "layout/$profile group_mode/$source global",
        "order/$profile/groups source_country/$source/BE k",
        "order/$profile/groups source_country_theme/$source/BE/sport m",
        "personal_group/$profile/G name/$source Mine there",
        "personal_group/$profile/G position/$source p",
        "personal_group/$profile/G shown_in/$source 1",
    )

    /** What a source said of the order, the ranking and the groups goes with it; what it hid does for a child alone, and what it showed never does. */
    @Test
    fun whatIsSaidForASourceFollowsItWhenItIsMerged() = filled {
        listOf(adult, child).forEach { phone.sayOf(goes, it) }
        exchange()
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(tv).merge(TwinSources(stays, goes)))
        converge()
        listOf(tv, phone).forEach { device ->
            assertEquals(partsOf(stays, adult) + partsOf(stays, child), device.said("/$stays").filterNot { it.startsWith("source") || it.startsWith("device/") }.toSet())
            assertEquals(emptySet(), device.said("/$goes").filterNot { it.startsWith("source_twins/") }.toSet())
            assertEquals(emptySet(), device.elements("hidden/$adult"))
            assertEquals(setOf("source_country/$stays/BE", "source_country_theme/$stays/BE/sport"), device.elements("hidden/$child"))
        }
    }

    /** The country was hidden from the child in the one that went: it follows, and an exception alone would show nothing. */
    @Test
    fun aCountryHiddenInTheSourceThatWentIsShownAgainInTheOneThatStayed() = filled {
        val belgium = Country("BE")
        phone.put("hidden/$child", InSource(goes, belgium).encode())
        phone.put("hidden/$child", belgium.encode())
        exchange()
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(tv).merge(TwinSources(stays, goes)))
        converge()
        fun JournalBench.isHidden() = database.transactionWithResult { database.partsOf(child, stays).hiddenOf(database.latestAdditionsOf(OverlayRecord.Hidden(child))) }.contains(belgium)
        listOf(tv, phone).forEach { assertTrue(it.isHidden()) }
        clock.instant += 1.minutes
        // Another source has the common one hold: with a single one, both would go.
        tv.add("Other")
        converge()

        val shown = assertNotNull(phone.editor.profile(child).inListOf(stays).show(listOf(belgium), PinPass(child)))
        converge()
        listOf(tv, phone).forEach {
            assertFalse(it.isHidden())
            assertEquals(setOf(belgium.encode(), InSource(stays, belgium, isShown = true).encode()), it.elements("hidden/$child"))
        }
        clock.instant += 1.minutes
        assertNotNull(shown.undo())
        converge()
        listOf(tv, phone).forEach { assertTrue(it.isHidden()) }
    }

    @Test
    fun whatTheOneThatStaysWasGivenLaterIsKept() = filled {
        phone.write("layout/$adult", "ranking/$goes", "theme")
        phone.write("layout/$adult", "group_mode/$goes", "global")
        clock.instant += 1.minutes
        phone.write("layout/$adult", "ranking/$stays", "country")
        exchange()
        clock.instant += 1.minutes
        assertEquals(TwinMerge.DONE, twins(tv).merge(TwinSources(stays, goes)))
        converge()
        listOf(tv, phone).forEach { assertEquals(setOf("layout/$adult ranking/$stays country", "layout/$adult group_mode/$stays global"), it.said("layout/$adult")) }
    }

    @Test
    fun whatIsSaidForASourceGoesWithItWhenItIsDeleted() = filled {
        phone.sayOf(goes, adult)
        exchange()
        tv.registry.delete(goes)
        converge()
        listOf(tv, phone).forEach { device ->
            assertEquals(emptySet(), device.said("/$goes"))
            assertEquals(emptySet(), device.elements("hidden/$adult"))
        }
    }

    /** [gesture] takes the rest of what it is about away. */
    private fun answersStayAfter(gesture: suspend () -> Unit) = filled {
        tv.answerAll()
        exchange()
        val before = tv.answers()
        assertEquals(4, before.size)
        clock.instant += 1.minutes
        gesture()
        converge()
        listOf(tv, phone).forEach { assertEquals(before, it.answers()) }
    }

    @Test
    fun whatAParentAnsweredStaysOnceTheSourcesAreMerged() = answersStayAfter { assertEquals(TwinMerge.DONE, twins(tv).merge(TwinSources(stays, goes))) }

    @Test
    fun whatAParentAnsweredStaysOnceTheProfilesAreMerged() = answersStayAfter { assertEquals(TwinMerge.DONE, twins(phone).merge(TwinProfiles(adult, twin))) }

    @Test
    fun whatAParentAnsweredStaysOnceTheSourceThatIsRefusedIsDeleted() = answersStayAfter { tv.registry.delete(goes) }

    @Test
    fun whatAParentAnsweredStaysOnceTheSourceThatIsAllowedIsDeleted() = answersStayAfter { phone.registry.delete(stays) }

    @Test
    fun whatAParentAnsweredStaysOnceTheProfileIsDeleted() = answersStayAfter { assertEquals(ProfileChange.DONE, tv.profiles.delete(child, PinPass(child))) }

    // --- what tells of a merge

    /** Nobody heard of the merge when what it was made into goes as well: it is told all the same. */
    @Test
    fun aMergeIsToldThoughTheSourceThatStayedIsDeletedBeforeItIs() = filled {
        assertEquals(TwinMerge.DONE, twins(tv).merge(TwinSources(stays, goes)))
        clock.instant += 1.minutes
        tv.registry.delete(stays)
        converge()
        listOf(tv, phone).forEach { assertEquals(setOf("source_twins/$stays merged/$goes 1"), it.said("source_twins/$stays")) }
    }

    @Test
    fun aMergeIsToldThoughTheProfileThatStayedIsDeletedBeforeItIs() = filled {
        tv.profiles.create("Another")
        exchange()
        assertEquals(TwinMerge.DONE, twins(tv).merge(TwinProfiles(adult, twin)))
        clock.instant += 1.minutes
        assertEquals(ProfileChange.DONE, tv.profiles.delete(adult))
        converge()
        listOf(tv, phone).forEach { assertEquals(setOf("profile_twins/$adult merged/$twin 1"), it.said("profile_twins/$adult")) }
    }

    private fun said(record: String, field: String, value: Any?, millis: Long, by: String = "a") = OverlayField(record, field, valueOf(value), Hlc(millis, 0, by))

    private fun added(record: String, element: String, millis: Long) = OverlaySetEntry(record, element, Hlc(millis, 0, "a"), null)

    private fun deletedSource(id: String) = OverlaySetEntry("deleted_sources", id, ZERO, null)

    /** One went into two, the first of which went further: whoever reads it, and in whatever order, takes what comes late to the same one. */
    @Test
    fun aSourceMergedIntoTwoIsFollowedToTheSameOneEverywhere() = filled {
        // Each time others, for the next one not to be read with the former.
        listOf("U" to "T1", "B" to "B2").forEachIndexed { index, (further, expected) ->
            val n = index + 1
            val merges = listOf(
                ReceivedRecords(listOf(said("source_twins/S$n", "merged/A$n", 1, 1)), listOf(deletedSource("A$n"))),
                ReceivedRecords(listOf(said("source_twins/T$n", "merged/A$n", 1, 2)), listOf(deletedSource("A$n"))),
                ReceivedRecords(listOf(said("source_twins/$further$n", "merged/S$n", 1, 3)), listOf(deletedSource("S$n"))),
            )
            val late = ReceivedRecords(emptyList(), listOf(added("favorites/$adult", "channel/A$n/one", 4)))
            listOf(tv to merges, phone to merges.reversed()).forEach { (device, all) ->
                (all + late).forEach { assertTrue(device.receiver.receive(it)) }
                assertEquals(setOf("channel/$expected/one"), device.elements("favorites/$adult").filter { "$n/" in it }.toSet())
            }
        }
    }

    /** What stays of a source that is gone would otherwise have every list made again at each reading. */
    @Test
    fun theSameStateReadTwiceHasNoListMadeAgain() = filled {
        val state = ReceivedRecords(
            listOf(said("source_twins/S", "merged/A", 1, 1), said("source_twins/$stays", "merged/S", 1, 2), said("profile_twins/Q", "merged/R", 1, 1), said("profile_twins/$adult", "merged/Q", 1, 2)),
            listOf(deletedSource("A"), deletedSource("S"), OverlaySetEntry("deleted_profiles", "R", ZERO, null), OverlaySetEntry("deleted_profiles", "Q", ZERO, null), added("hidden/$adult", "country/BE", 3)),
        )
        assertTrue(tv.receiver.receive(state))
        fun outdated() = tv.database.effectiveListQueries.selectOutdated().executeAsList()
        outdated().forEach { tv.lists.compute(it) }
        assertEquals(emptyList(), outdated())

        assertTrue(tv.receiver.receive(state))

        assertEquals(emptyList(), outdated())
        // A line that is new still has them made again.
        assertTrue(tv.receiver.receive(ReceivedRecords(listOf(said("child_sources/$child", "allowed/$stays", 0, 4)), emptyList())))
        assertEquals(listOf(child), outdated())
    }

    // --- what a former version left

    /** Writes the rows as a version that takes nothing of them away kept them. */
    private fun JournalBench.leave(vararg fields: OverlayField) = fields.forEach { field ->
        val (text, integer) = (field.value as? OverlayValue.Text)?.value to (field.value as? OverlayValue.Integer)?.value
        database.overlayFieldQueries.replace(field.recordId, field.field, text, integer, field.hlc.physicalMillis, field.hlc.counter.toLong(), field.hlc.deviceId, null, null)
    }

    @Test
    fun whatAFormerVersionLeftOfASourceIsPutRightOnce() = filled {
        assertEquals(TwinMerge.DONE, twins(tv).merge(TwinSources(stays, goes)))
        converge()
        val deleted = "11111111-0000-4000-8000-000000000000"
        assertTrue(tv.receiver.receive(ReceivedRecords(emptyList(), listOf(deletedSource(deleted)))))
        tv.write("layout/$adult", "ranking/$stays", "country")
        tv.leave(
            said("layout/$adult", "ranking/$goes", "theme", 5), said("layout/$adult", "group_mode/$goes", "global", 5), said("layout/$adult", "ranking/$deleted", "theme", 5),
            said("personal_group/$adult/G", "name/$goes", "Mine there", 5), said("order/$adult/groups", "source_country/$deleted/BE", "k", 5),
            said("child_sources/$child", "allowed/$goes", 0, 5), said("child_sources/$child", "allowed/$deleted", 0, 5),
        )
        listOf(adult, child).forEach { profile ->
            listOf("source_country/$goes/BE", "shown_country/$goes/FR", "source_country/$deleted/BE").forEach { tv.database.overlaySetQueries.replace("hidden/$profile", it, Hlc(5, 0, "a").encode(), null) }
        }
        val waiting = tv.waiting()
        val answers = tv.answers()
        fun outdated() = tv.database.effectiveListQueries.selectOutdated().executeAsList()
        outdated().forEach { tv.lists.compute(it) }

        tv.database.sweepSourceParts(clock)

        assertEquals(setOf("layout/$adult ranking/$stays country", "layout/$adult group_mode/$stays global"), tv.said("layout/$adult"))
        assertEquals(setOf("personal_group/$adult/G name/$stays Mine there"), tv.said("personal_group/"))
        assertEquals(emptySet(), tv.said("order/"))
        assertEquals(setOf("source_country/$stays/BE"), tv.elements("hidden/$child"))
        assertEquals(emptySet(), tv.elements("hidden/$adult"))
        assertEquals(answers, tv.answers())
        assertEquals(setOf("source_twins/$stays merged/$goes 1"), tv.said("source_twins/"))
        // What is moved is told, for a snapshot of a former version not to take it away from here later, and nothing else.
        assertEquals(setOf("layout/$adult group_mode/$stays", "personal_group/$adult/G name/$stays", "hidden/$child source_country/$stays/BE +"), tv.waiting() - waiting)
        assertTrue(adult in outdated())
        // Once, and what comes later is taken away as it comes.
        tv.leave(said("layout/$adult", "ranking/$deleted", "theme", 5))
        tv.database.sweepSourceParts(clock)
        assertEquals(1, tv.said("ranking/$deleted").size)
        exchange()
        assertEquals(setOf("source_country/$stays/BE"), phone.elements("hidden/$child"))
    }

    // --- the clock value of nothing, and the date of a gesture

    /** No field had it before. */
    @Test
    fun aFieldOfTheClockValueOfNothingIsToldAndLosesToAnyOther() = filled {
        tv.write("child_sources/$child", "sources_set", "$goes/$stays", ZERO)
        converge()
        assertEquals(setOf("child_sources/$child sources_set $goes/$stays 0 0 "), phone.answers())
        val at = phone.at()
        phone.write("child_sources/$child", "sources_set", "", at)
        converge()
        assertEquals(setOf("child_sources/$child sources_set  ${at.physicalMillis} 0 $PHONE"), tv.answers())
    }

    @Test
    fun twoDevicesThatSettleAChildAtOnceKeepOneList() = filled {
        val (lesser, greater) = listOf("$goes/a", "$goes/b")
        tv.write("child_sources/$child", "sources_set", greater, ZERO)
        phone.write("child_sources/$child", "sources_set", lesser, ZERO)
        converge()
        assertEquals(setOf("child_sources/$child sources_set $greater 0 0 "), tv.answers())
    }

    /** The phone says yes offline, the television says no two hours later and tells it, the phone tells its own six hours after that. */
    private fun answeredOffline(yes: Int, no: Int, expected: Int) = filled {
        val day = clock.instant
        val order = listOf(yes to { phone.write("child_sources/$child", "allowed/$stays", 1) }, no to { tv.write("child_sources/$child", "allowed/$stays", 0) }).sortedBy { it.first }
        order.forEach { (hour, answer) ->
            clock.instant = day + hour.hours
            answer()
        }
        open(tv)
        clock.instant = day + 18.hours
        converge()
        val at = (day + (if (expected == 1) yes else no).hours).toEpochMilliseconds()
        listOf(tv, phone).forEach { assertEquals(setOf("child_sources/$child allowed/$stays $expected $at 0 ${if (expected == 1) PHONE else DEVICE}"), it.answers()) }
    }

    @Test
    fun anAnswerHasTheDateOfItsGestureAndNotThatOfItsSending() = answeredOffline(yes = 10, no = 12, expected = 0)

    @Test
    fun aLaterAnswerWinsThoughItIsToldLast() = answeredOffline(yes = 13, no = 12, expected = 1)

    /** A device does not give itself a source, nor does another one for it. */
    @Test
    fun noValueOfADeviceAloneIsKeptOfWhatAParentAnswered() = filled {
        val device = "device/${phone.device}"
        val refused = listOf("own/child_sources/$child/allowed%2F$stays", "own/child_sources/$child/sources_set", "own/profile/$child/later")
        assertTrue(tv.receiver.receive(ReceivedRecords(refused.map { said(device, it, 1, 5) } + said(device, "own/layout/$child/ranking%2F$stays", "theme", 5), emptyList())))
        assertEquals(setOf("$device own/layout/$child/ranking%2F$stays theme"), tv.said("$device own/"))
    }

    // --- a group that is in no list any more

    /** Taken out of the list of each source by a device that did not know of the other: nothing is left of it, and all of them write the same. */
    @Test
    fun aGroupTakenOutOfEverySourceIsDeleted() = filled {
        tv.write("personal_group/$adult/G", "name", "Mine")
        listOf(stays, goes).forEach { tv.write("personal_group/$adult/G", "shown_in/$it", 1) }
        exchange()
        clock.instant += 1.minutes
        val first = tv.at()
        tv.write("personal_group/$adult/G", "shown_in/$stays", 0, first)
        clock.instant += 1.minutes
        val last = phone.at(counter = 4)
        phone.write("personal_group/$adult/G", "shown_in/$goes", 0, last)
        converge()
        listOf(tv, phone).forEach { device ->
            assertEquals(setOf(OverlayField("personal_group/$adult/G", "name", OverlayValue.Cleared, last.copy(counter = 5))), device.overlay.read("personal_group/$adult/G").values.filter { it.field == "name" }.toSet())
        }
    }

    @Test
    fun aGroupThatHasAChannelOrIsShownSomewhereIsNotDeleted() = filled {
        tv.write("personal_group/$adult/G", "name", "Mine")
        tv.write("personal_group/$adult/H", "name", "Also mine")
        tv.write("personal_group/$adult/G", "shown_in/$stays", 0)
        tv.write("personal_group/$adult/H", "shown_in/$stays", 0)
        tv.write("personal_group/$adult/H", "shown_in/$goes", 1)
        tv.put("personal_group/$adult/G", "channel/$goes/one")
        converge()
        assertEquals(setOf("personal_group/$adult/G name Mine", "personal_group/$adult/H name Also mine"), phone.said(" name").filter { it.startsWith("personal_group") }.toSet())
        // Its last channel goes with its source, and nobody deleted it.
        clock.instant += 1.minutes
        phone.registry.delete(goes)
        converge()
        listOf(tv, phone).forEach { assertEquals(setOf("personal_group/$adult/G name Mine", "personal_group/$adult/H name Also mine"), it.names()) }
    }

    private fun JournalBench.names() = said(" name").filter { it.startsWith("personal_group") }.toSet()

    private fun JournalBench.takeOut(element: String) {
        val tags = texts("SELECT tag FROM overlay_set WHERE record_id = 'personal_group/$adult/G' AND element = '$element' AND removed_at IS NULL")
        val removed = tags.map { OverlaySetEntry("personal_group/$adult/G", element, Hlc.decode(it)!!, clock.instant.toEpochMilliseconds()) }
        database.transaction { OverlayRows(database).keepEntries(removed, isOwn = true) }
    }

    /** A former version takes the last channel of a source out to put another one, and says nothing of the list of that source. Before the group is taken out of the other one, or after. */
    private fun lastChannelRemovedInSilence(isBefore: Boolean) = filled {
        tv.write("personal_group/$adult/G", "name", "Mine")
        listOf("channel/$stays/one", "channel/$goes/one").forEach { tv.put("personal_group/$adult/G", it) }
        exchange()
        fun former() {
            clock.instant += 1.minutes
            phone.takeOut("channel/$goes/one")
        }
        if (isBefore) former()
        clock.instant += 1.minutes
        tv.takeOut("channel/$stays/one")
        tv.write("personal_group/$adult/G", "shown_in/$stays", 0)
        if (!isBefore) former()
        converge()
        listOf(tv, phone).forEach { assertEquals(setOf("personal_group/$adult/G name Mine"), it.names()) }
        // Not even when the list that is left out in between was taken out of once.
        clock.instant += 1.minutes
        phone.write("personal_group/$adult/G", "shown_in/$goes", 0, Hlc(clock.instant.toEpochMilliseconds() - 600_000, 0, "c"))
        converge()
        listOf(tv, phone).forEach { assertEquals(setOf("personal_group/$adult/G name Mine"), it.names()) }
        clock.instant += 1.minutes
        phone.put("personal_group/$adult/G", "channel/$goes/two")
        converge()
        assertEquals(setOf("channel/$goes/two"), tv.elements("personal_group/$adult/G"))
    }

    @Test
    fun aGroupIsKeptWhenAFormerVersionRemovesItsLastChannelLater() = lastChannelRemovedInSilence(isBefore = false)

    @Test
    fun aGroupIsKeptWhenAFormerVersionHadRemovedItsLastChannelBefore() = lastChannelRemovedInSilence(isBefore = true)

    /** The gesture that takes the last channel of a source out says that the group stays: it comes in the next entry when the first one is full. */
    @Test
    fun aGroupIsKeptWhileWhatKeepsItIsStillToCome() = filled {
        tv.write("personal_group/$adult/G", "name", "Mine")
        tv.put("personal_group/$adult/G", "channel/$goes/one")
        tv.write("personal_group/$adult/G", "shown_in/$stays", 0)
        exchange()
        clock.instant += 1.minutes
        phone.takeOut("channel/$goes/one")
        converge()
        phone.write("personal_group/$adult/G", "shown_in/$goes", 1)
        converge()
        listOf(tv, phone).forEach { assertEquals(setOf("personal_group/$adult/G name Mine"), it.names()) }
    }

    @Test
    fun aGroupRenamedSinceItWasTakenOutIsThereAgain() = filled {
        tv.write("personal_group/$adult/G", "shown_in/$stays", 0)
        clock.instant += 1.minutes
        tv.write("personal_group/$adult/G", "name", "Again")
        converge()
        assertEquals(setOf("personal_group/$adult/G name Again"), phone.said(" name").filter { it.startsWith("personal_group") }.toSet())
    }

    private companion object {
        val ZERO = Hlc(0, 0, "")
    }
}
