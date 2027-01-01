package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.CategoryArrangementStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.db.ReminderEnd
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ChildSources
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.EpisodesSeenContent
import io.github.zimbrel.qorvel.core.overlay.MoviesSeenContent
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.LastEpisode
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.ReminderContent
import io.github.zimbrel.qorvel.core.overlay.ResumePoint
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.START
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleCategory
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.core.overlay.WatchedChannel
import io.github.zimbrel.qorvel.core.overlay.favouriteTitlesOf
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.overlay.recordOf
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** What was watched and arranged of the series, and what is still to come, once two sources or two profiles are one. Fictive values only. */
class TwinWatchedTest : SyncBench() {
    private lateinit var tvSource: String
    private lateinit var phoneSource: String
    private lateinit var tvProfile: String
    private lateinit var phoneProfile: String

    /** One place where something was watched: a source, in a profile. */
    private data class Place(val profile: String, val source: String)

    /** Whether the sources are merged, or the profiles: what goes and what stays differ by that alone. */
    private val gone get() = if (isOfSources) Place(tvProfile, phoneSource) else Place(phoneProfile, tvSource)
    private val kept get() = Place(tvProfile, tvSource)
    private var isOfSources = true

    private fun twins(device: JournalBench) = device.run {
        TwinStore(database, secrets, registry, rows, profiles, EpgMatchStore(database, io), hlc, guard, DeviceSettingStore(database, clock), io)
    }

    private suspend fun JournalBench.fill(name: String): Pair<String, String> {
        profiles.ensureDefault()
        val source = registry.add(name, SourceAddress("panel.example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        sql("UPDATE source SET last_refreshed_at = 1")
        clock.instant += 1.minutes
        return source to profiles.current().id
    }

    /** Both devices know both sources and both profiles: [body] is run for the sources, or for the profiles. */
    private fun filled(isOfSources: Boolean, body: suspend () -> Unit) {
        this.isOfSources = isOfSources
        test(before = {
            tv.fill("Living room TV").let { (source, profile) -> tvSource = source; tvProfile = profile }
            phone.fill("My phone").let { (source, profile) -> phoneSource = source; phoneProfile = profile }
        }) {
            exchange()
            later()
            body()
        }
    }

    private fun later() {
        clock.instant += 1.minutes
    }

    private suspend fun merge(device: JournalBench) {
        later()
        assertEquals(TwinMerge.DONE, if (isOfSources) twins(device).merge(TwinSources(tvSource, phoneSource)) else twins(device).merge(TwinProfiles(tvProfile, phoneProfile)))
        later()
    }

    private suspend fun JournalBench.stop(place: Place, series: String, episode: String, position: Long) =
        episodes.write(place.profile, place.source, series, episode, position, 60_000).also { later() }

    private suspend fun JournalBench.end(place: Place, series: String, episode: String) = episodes.writeSeen(place.profile, place.source, series, episode).also { later() }

    private suspend fun JournalBench.position(series: String, episode: String): Long? = episodes.read(kept.profile, kept.source, series, episode)?.positionMs

    private suspend fun JournalBench.seen(series: String): Set<String> = episodes.seenOf(kept.profile, kept.source, series).first()

    private suspend fun JournalBench.last(series: String): String? = episodes.last(kept.profile, kept.source, series)

    /** [check] holds where it was merged, then on both devices once each heard of it. */
    private suspend fun everywhere(merging: JournalBench, check: suspend (JournalBench) -> Unit) {
        merge(merging)
        check(merging)
        exchange()
        assertSame()
        listOf(tv, phone).forEach { check(it) }
    }

    private fun seriesFollow(isOfSources: Boolean) = filled(isOfSources) {
        phone.stop(gone, "s", "begun", 5_000)
        phone.end(gone, "s", "seen")
        phone.stop(gone, "s", "last", 7_000)
        everywhere(phone) {
            assertEquals(listOf(5_000L, null, 7_000L), listOf("begun", "seen", "last").map { episode -> it.position("s", episode) })
            assertEquals(setOf("seen"), it.seen("s"))
            assertEquals("last", it.last("s"))
        }
    }

    @Test
    fun aSeriesFollowsItsSource() = seriesFollow(isOfSources = true)

    @Test
    fun aSeriesFollowsItsProfile() = seriesFollow(isOfSources = false)

    /** Each device names the other one that stopped it, whichever of them merged. */
    private fun names(isOfSources: Boolean) = filled(isOfSources) {
        tv.stop(gone, "s", "begun", 5_000)
        tv.movies.write(gone.profile, gone.source, "m", 6_000, 60_000)
        exchange()
        everywhere(phone) {
            val name = if (it === tv) null else "Living room"
            assertEquals(listOf(name, name), listOf(it.episodes.read(kept.profile, kept.source, "s", "begun")!!.stoppedOn, it.movies.read(kept.profile, kept.source, "m")!!.stoppedOn))
        }
    }

    @Test
    fun whatFollowsItsSourceKeepsTheNameOfTheDeviceThatStoppedIt() = names(isOfSources = true)

    @Test
    fun whatFollowsItsProfileKeepsTheNameOfTheDeviceThatStoppedIt() = names(isOfSources = false)

    /** Both went on in the same series: of each episode the last stop, all those seen, and the last one watched. */
    private fun conflict(isOfSources: Boolean, isLastOnGone: Boolean) = filled(isOfSources) {
        val (first, second) = if (isLastOnGone) kept to gone else gone to kept
        phone.stop(first, "s", "both", 9_000)
        phone.end(first, "s", "seen first")
        phone.stop(first, "s", "ended since", 3_000)
        phone.end(first, "s", "begun again")
        phone.stop(second, "s", "both", 4_000)
        phone.end(second, "s", "ended since")
        phone.end(second, "s", "seen second")
        phone.stop(second, "s", "begun again", 2_000)
        everywhere(phone) {
            assertEquals(listOf(4_000L, null, 2_000L), listOf("both", "ended since", "begun again").map { episode -> it.position("s", episode) })
            assertEquals(setOf("seen first", "seen second", "ended since", "begun again"), it.seen("s"))
            assertEquals("begun again", it.last("s"))
        }
    }

    @Test
    fun ofASeriesOfTwoSourcesTheLastStopStaysWhenItIsOnTheOneThatGoes() = conflict(isOfSources = true, isLastOnGone = true)

    @Test
    fun ofASeriesOfTwoSourcesTheLastStopStaysWhenItIsOnTheOneThatStays() = conflict(isOfSources = true, isLastOnGone = false)

    @Test
    fun ofASeriesOfTwoProfilesTheLastStopStaysWhenItIsOnTheOneThatGoes() = conflict(isOfSources = false, isLastOnGone = true)

    @Test
    fun ofASeriesOfTwoProfilesTheLastStopStaysWhenItIsOnTheOneThatStays() = conflict(isOfSources = false, isLastOnGone = false)

    /** The one that merges heard of nothing: what the other one holds goes there all the same, and is told. */
    private fun untold(isOfSources: Boolean) = filled(isOfSources) {
        phone.stop(gone, "s", "begun", 5_000)
        phone.end(gone, "s", "seen")
        tv.stop(kept, "s", "begun", 1_000)
        phone.stop(gone, "t", "begun", 6_000)
        val slot = programme()
        assertEquals(ReminderEnd.DONE, phone.reminders.add(gone.profile, Channel(gone.source, "one"), slot))
        merge(tv)
        exchange()
        assertSame()
        listOf(tv, phone).forEach {
            assertEquals(listOf(1_000L, null), listOf("begun", "seen").map { episode -> it.position("s", episode) })
            assertEquals(6_000L, it.position("t", "begun"))
            assertEquals(setOf("seen"), it.seen("s"))
            assertEquals(listOf("begun", "begun"), listOf(it.last("s"), it.last("t")))
            assertEquals(listOf("one"), it.wanted())
        }
    }

    @Test
    fun whatTheOtherDeviceDidNotTellOfASourceFollowsIt() = untold(isOfSources = true)

    @Test
    fun whatTheOtherDeviceDidNotTellOfAProfileFollowsIt() = untold(isOfSources = false)

    /** The journal forgets it a day after its end, the device much later: it is not to be told as a new one. */
    private fun over(isOfSources: Boolean) = filled(isOfSources) {
        phone.reminders.add(gone.profile, Channel(gone.source, "one"), programme())
        exchange()
        clock.instant += 7.hours
        merge(phone)
        assertEquals(listOf("one"), phone.wanted())
        assertEquals(emptyList(), phone.waiting().filter { it.startsWith("reminder/") })
    }

    @Test
    fun aReminderThatIsOverFollowsItsSourceWithoutAWord() = over(isOfSources = true)

    @Test
    fun aReminderThatIsOverFollowsItsProfileWithoutAWord() = over(isOfSources = false)

    private fun programme() = clock.instant.let { ListedProgramme(it + 5.hours, it + 6.hours, "Fictive") }

    private fun JournalBench.wanted() = texts("SELECT channel_key FROM reminder WHERE profile_id = '${kept.profile}' AND source_id = '${kept.source}' ORDER BY channel_key")

    /** A backup made before, of a device that never comes back. */
    private fun late(isOfSources: Boolean) = filled(isOfSources) {
        phone.stop(gone, "s", "begun", 5_000)
        phone.end(gone, "s", "seen")
        phone.stop(gone, "s", "last", 6_000)
        phone.reminders.add(gone.profile, Channel(gone.source, "one"), programme())
        val former = phone.told()
        merge(tv)
        assertTrue(tv.receiver.receive(ReceivedRecords(former.fields, former.entries), isToBeTold = true))
        assertEquals(listOf(5_000L, null, 6_000L), listOf("begun", "seen", "last").map { tv.position("s", it) })
        assertEquals(setOf("seen"), tv.seen("s"))
        assertEquals("last", tv.last("s"))
        assertEquals(listOf("one"), tv.wanted())
        // The one it is of comes back after all.
        exchange()
        assertSame()
        assertEquals(6_000L, phone.position("s", "last"))
    }

    @Test
    fun whatIsReadLateOfASourceFollowsIt() = late(isOfSources = true)

    @Test
    fun whatIsReadLateOfAProfileFollowsIt() = late(isOfSources = false)

    /** Taken out of those begun, or taken off, last: the other side does not bring it back, whichever it is. */
    private fun takenOut(isOfSources: Boolean, isOnGone: Boolean) = filled(isOfSources) {
        val slot = programme()
        listOf(gone, kept).forEach {
            phone.stop(it, "s", "begun", 5_000)
            phone.reminders.add(it.profile, Channel(it.source, "one"), slot)
        }
        exchange()
        later()
        val place = if (isOnGone) gone else kept
        phone.episodes.take(place.profile, place.source, "s")
        phone.texts("SELECT id FROM reminder WHERE profile_id = '${place.profile}' AND source_id = '${place.source}'").forEach { phone.reminders.remove(place.profile, it) }
        everywhere(phone) {
            assertNull(it.last("s"))
            assertEquals(emptyList(), it.wanted())
            assertEquals(5_000L, it.position("s", "begun"))
        }
    }

    @Test
    fun whatWasTakenOutOfTheSourceThatGoesIsOut() = takenOut(isOfSources = true, isOnGone = true)

    @Test
    fun whatWasTakenOutOfTheSourceThatStaysIsOut() = takenOut(isOfSources = true, isOnGone = false)

    @Test
    fun whatWasTakenOutOfTheProfileThatGoesIsOut() = takenOut(isOfSources = false, isOnGone = true)

    @Test
    fun whatWasTakenOutOfTheProfileThatStaysIsOut() = takenOut(isOfSources = false, isOnGone = false)

    /** Where a category is, and that it is hidden by the profile that goes, holds. In a source that goes it was there twice, and shows once. */
    private fun categories(isOfSources: Boolean) = filled(isOfSources) {
        TitleKind.entries.forEach { kind ->
            val category = TitleCategory(kind, gone.source, "hidden")
            phone.editor.profile(gone.profile).hide(mapOf(category to "Fictive")).issued()
            phone.overlay.write(OverlayRecord.Order(gone.profile, OrderContainer.TitleCategories(kind)).encode(), mapOf(TitleCategory(kind, gone.source, "placed").encode() to OverlayValue.Text("V"))).issued()
        }
        everywhere(phone) { device ->
            TitleKind.entries.forEach { kind ->
                val arranged = CategoryArrangementStore(device.database, io).read(kept.profile, kind, kept.source)
                assertEquals(if (isOfSources) emptySet() else setOf("hidden"), arranged.hidden)
                assertEquals(setOf("placed"), arranged.places.keys)
                assertTrue(device.overlay.read(OverlayRecord.CategoryMeta(TitleCategory(kind, kept.source, "hidden")).encode()).isNotEmpty())
            }
        }
    }

    @Test
    fun theCategoriesOfASourceKeepTheirPlacesAlone() = categories(isOfSources = true)

    @Test
    fun theCategoriesHiddenByAProfileStayHidden() = categories(isOfSources = false)

    /** They follow in the favourites and in the lists, at their places, with their names. */
    private fun titles(isOfSources: Boolean) = filled(isOfSources) {
        val lists = TitleKind.entries.associateWith { kind ->
            val titles = phone.editor.profile(gone.profile).titles
            val first = Title(kind, gone.source, "first")
            titles.addFavourite(first, "Fictive").issued()
            val made = titles.create(kind, "Mine", first to "Fictive").also { it.result.issued() }
            assertNotNull(titles.add(made.id, Title(kind, gone.source, "second"), "Fictive")).issued()
            made.id
        }
        everywhere(phone) { device ->
            val titles = device.editor.profile(kept.profile).titles
            val favourites = device.database.transactionWithResult { device.database.favouriteTitlesOf(kept.profile) }
            assertEquals(TitleKind.entries.map { Title(it, kept.source, "first") }.toSet(), favourites.toSet())
            assertEquals(lists.mapValues { (kind, id) -> id to listOf("first", "second").map { Title(kind, kept.source, it) } }, titles.playlists().associate { it.kind to (it.id to it.titles) })
            TitleKind.entries.forEach { assertTrue(device.overlay.read(OverlayRecord.TitleMeta(Title(it, kept.source, "second")).encode()).isNotEmpty()) }
        }
    }

    @Test
    fun theTitlesKeptOfASourceFollowIt() = titles(isOfSources = true)

    @Test
    fun theTitlesKeptByAProfileFollowIt() = titles(isOfSources = false)

    /** What an adult hid of the source that goes was there twice. What a child does not see, nobody shows it. */
    @Test
    fun theGroupsAndTheCategoriesOfTheSourceThatGoesStayHiddenFromAChildAlone() = filled(isOfSources = true) {
        val child = phone.profiles.createChild("Zoé", phone.pins.secretOf(Pin.of("1234")!!))!!
        listOf(kept.profile, child).forEach { profile ->
            val editor = phone.editor.profile(profile)
            editor.hide(Delivered(ProviderGroup(gone.source, "there"), "Delivered")).issued()
            editor.hide(Delivered(ProviderGroup(kept.source, "here"), "Delivered")).issued()
            editor.hide(Country("FR")).issued()
            TitleKind.entries.forEach { kind -> listOf(gone.source to "there", kept.source to "here").forEach { (source, key) -> editor.hide(mapOf(TitleCategory(kind, source, key) to "Fictive")).issued() } }
        }
        everywhere(phone) { device ->
            mapOf(kept.profile to setOf("here"), child to setOf("here", "there")).forEach { (profile, expected) ->
                assertEquals(expected.map { ProviderGroup(kept.source, it) }.toSet() + Country("FR"), device.editor.profile(profile).hidden())
                TitleKind.entries.forEach { kind -> assertEquals(expected, CategoryArrangementStore(device.database, io).read(profile, kind, kept.source).hidden) }
            }
        }
    }

    /** A list goes on whole, in its order, wherever its channels are now; one that was taken out stays out, and a deleted list stays so. */
    private fun playlists(isOfSources: Boolean) = filled(isOfSources) {
        val lists = phone.editor.profile(gone.profile).playlists
        fun channels(vararg keys: String) = keys.map { Delivered(Channel(gone.source, it), "Delivered") }
        val list = lists.create("Evening", channels("b", "a", "out"), firstNumber = 40).also { it.result.issued() }.id
        val deleted = lists.create("Former", channels("a")).also { it.result.issued() }.id
        lists.remove(list, channels("out").map { it.item }).issued()
        lists.delete(deleted).issued()
        everywhere(phone) { device ->
            val its = device.editor.profile(kept.profile).playlists
            assertEquals(listOf("Evening" to 40), its.all().values.map { it.name to it.firstNumber })
            assertEquals(listOf("b", "a").map { Channel(kept.source, it) }, its.members(list))
        }
    }

    @Test
    fun aPlaylistFollowsTheSourceOfItsChannels() = playlists(isOfSources = true)

    @Test
    fun aPlaylistFollowsItsProfile() = playlists(isOfSources = false)

    /** The profile that hid it has no row any more to tell that it was an adult's: the one that it went into has. */
    @Test
    fun whatAFormerBackupHidesInTwoThatWentIsNotHidden() = filled(isOfSources = true) {
        phone.editor.profile(phoneProfile).hide(Delivered(Channel(phoneSource, "one"), "Delivered")).issued()
        val former = SharedStateReader(phone.database, phone.secrets, SettingRegistry.ALL, io).read {}.first.run { ReceivedRecords(fields, entries) }
        merge(phone)
        isOfSources = false
        merge(phone)
        exchange()
        assertTrue(tv.receiver.receive(former, isToBeTold = true))
        exchange()
        assertSame()
        listOf(tv, phone).forEach { assertEquals(emptySet(), it.editor.profile(tvProfile).hidden()) }
    }

    /** The television took it off under its former name, and both names come at once to a device that knew of neither. */
    @Test
    fun aReminderTakenOffUnderItsFormerNameIsOffWhereBothNamesComeAtOnce() = filled(isOfSources = true) {
        merge(phone)
        exchange()
        val content = ReminderContent("one", clock.instant.toEpochMilliseconds(), (clock.instant + 1.days).toEpochMilliseconds(), "Fictive", true, 5)
        val now = clock.instant.toEpochMilliseconds()
        val fields = content.fields().map { (field, value) -> OverlayField(content.recordOf(tvProfile, tvSource).encode(), field, value, Hlc(now, 1, PHONE)) } +
            OverlayField(content.recordOf(tvProfile, phoneSource).encode(), START, OverlayValue.Cleared, Hlc(now, 2, PHONE))
        assertTrue(tv.receiver.receive(ReceivedRecords(fields, emptyList())))
        assertEquals(emptyList(), tv.wanted())
    }

    /** What a record of some kind is once the source S2 is merged into S1, then the profile P2 into P1. Null for one that goes with them, which [why] says, or that stays as it is when it [isForEver]. */
    private class Kind(val fields: Map<String, OverlayValue>, val record: OverlayRecord, val ofSource: OverlayRecord?, val ofProfile: OverlayRecord?, val why: String? = null, val isForEver: Boolean = false)

    /** Every kind of record there is, but for the marks of what was deleted. [source] and [profile] are where it is, or where it is to be. */
    private fun kinds(): List<Kind> {
        fun moving(fields: Map<String, OverlayValue>, isOfProfile: Boolean = true, isOfSource: Boolean = true, of: (profile: String, source: String) -> OverlayRecord) = Kind(
            fields, of(phoneProfile, phoneSource), of(if (isOfProfile) phoneProfile else tvProfile, if (isOfSource) tvSource else phoneSource), of(tvProfile, tvSource),
        )
        val one = OverlayValue.Integer(1)
        val x = mapOf("x" to one)
        val reminder = ReminderContent("one", clock.instant.toEpochMilliseconds(), (clock.instant + 1.days).toEpochMilliseconds(), "Fictive", true, 5)
        val point = ResumePoint(5, 9, "Phone", 5).fields()
        fun staying(record: OverlayRecord, why: String, fields: Map<String, OverlayValue> = x) = Kind(fields, record, null, null, why)
        return listOf(
            moving(x) { _, s -> OverlayRecord.ChannelMeta(Channel(s, "one")) },
            moving(x) { _, s -> OverlayRecord.GroupMeta(ProviderGroup(s, "g")) },
            moving(x) { _, s -> OverlayRecord.CategoryMeta(TitleCategory(TitleKind.SERIES, s, "c")) },
            moving(x) { _, s -> OverlayRecord.TitleMeta(Title(TitleKind.MOVIES, s, "m")) },
            moving(x) { p, _ -> OverlayRecord.TitleFavourites(p) },
            moving(x) { p, _ -> OverlayRecord.TitlePlaylist(p, "T") },
            moving(x) { p, _ -> OverlayRecord.Layout(p) },
            moving(x) { p, _ -> OverlayRecord.Hidden(p) },
            moving(x) { p, _ -> OverlayRecord.HiddenCategories(p) },
            moving(x) { p, s -> OverlayRecord.Order(p, ProviderGroup(s, "g")) },
            moving(x) { p, _ -> OverlayRecord.PersonalGroupMeta(p, PersonalGroup("G")) },
            moving(x) { p, _ -> OverlayRecord.Favourites(p) },
            moving(WatchedChannel(5, 5).fields()) { p, s -> SharedRecord.History(p, Channel(s, "one")) },
            moving(point) { p, s -> SharedRecord.Resume(p, ResumeTarget.Movie(s, "m")) },
            moving(point) { p, s -> SharedRecord.Resume(p, ResumeTarget.Episode(s, "s", "e")) },
            moving(point) { p, s -> SharedRecord.Resume(p, ResumeTarget.Replay(Channel(s, "one"), 5)) },
            moving(LastEpisode(5, "e").fields()) { p, s -> SharedRecord.SeriesWatched(p, s, "s") },
            moving(mapOf(EpisodesSeenContent.fieldOf("e") to OverlayValue.Integer(5))) { p, s -> SharedRecord.EpisodesSeen(p, s, "s") },
            moving(mapOf(MoviesSeenContent.fieldOf("m") to OverlayValue.Integer(5))) { p, s -> SharedRecord.MoviesSeen(p, s) },
            moving(point, isOfSource = false) { p, _ -> SharedRecord.Resume(p, ResumeTarget.Recording("R")) },
            moving(reminder.fields()) { p, s -> reminder.recordOf(p, s) },
            moving(x) { p, _ -> SharedRecord.Setting(p, "later") },
            moving(x) { p, _ -> SharedRecord.Playlist(p, "L") },
            moving(x) { _, _ -> SharedRecord.Variant("V") },
            moving(x) { _, _ -> SharedRecord.Guide("G") },
            moving(mapOf(SharedRecord.apartKeyOf("other") to one)) { _, s -> SharedRecord.SourceTwins(s) },
            moving(mapOf(SharedRecord.apartKeyOf("other") to one)) { p, _ -> SharedRecord.ProfileTwins(p) },
            staying(SharedRecord.Source(phoneSource), "the one that stays has its own name, settings and password"),
            staying(SharedRecord.Profile(phoneProfile), "the one that stays has its own name, PIN and cap"),
            staying(SharedRecord.SourceIndex(phoneSource), "the one that stays has its own channels"),
            staying(SharedRecord.SourceFile(phoneSource), "a list without an address is never the twin of another one"),
            staying(SharedRecord.HistoryErasure(phoneProfile), "it would take away what the other one watched"),
            staying(SharedRecord.Device(TABLET), "each device moves its own settings, and tells them again", mapOf("own/profile/$phoneProfile/accent" to one, "set/engine.channel/$phoneSource/one" to one)),
            Kind(mapOf(ChildSources.fieldOf(phoneSource) to one), OverlayRecord.ChildAnswers(phoneProfile), null, null, "what a parent answered outlives what it is about", isForEver = true),
        )
    }

    private fun kindsOf(type: Class<*>): List<Class<*>> = type.declaredClasses.filter { OverlayRecord::class.java.isAssignableFrom(it) || ResumeTarget::class.java.isAssignableFrom(it) }

    /** What another device would be told of. */
    private suspend fun JournalBench.records(): Map<String, Set<String>> {
        assertEquals(SealOutcome.DONE, seal())
        return SharedStateReader(database, secrets, SettingRegistry.ALL, io).read {}.first.fields.groupBy({ it.recordId }, { it.field }).mapValues { it.value.toSet() }
    }

    /** A kind that a later version brings is to be told here, or this fails: what a merge does of it was thought of, and it is not lost in silence. */
    @Test
    fun noKindOfRecordIsLostInSilence() = filled(isOfSources = true) {
        val kinds = kinds()
        val known = kindsOf(OverlayRecord::class.java) + kindsOf(SharedRecord::class.java) + kindsOf(ResumeTarget::class.java)
        val marks = listOf(OverlayRecord.Deletions::class.java, OverlayRecord.DeletedSources::class.java, OverlayRecord.DeletedProfiles::class.java)
        val told = kinds.flatMap { listOfNotNull(it.record.javaClass, (it.record as? SharedRecord.Resume)?.target?.javaClass) }
        assertEquals(emptySet(), (known - marks.toSet() - SharedRecord::class.java - told.toSet()).map { it.name }.toSet(), "what does a merge do of these?")

        // Those of the tables of the source and the profile are there already.
        val written = kinds.filterNot { it.record is SharedRecord.Source || it.record is SharedRecord.Profile }
        val fields = written.flatMap { kind -> kind.fields.map { (field, value) -> OverlayField(kind.record.encode(), field, value, Hlc(clock.instant.toEpochMilliseconds(), 1, PHONE)) } }
        assertTrue(tv.receiver.receive(ReceivedRecords(fields, emptyList<OverlaySetEntry>())))
        written.forEach { assertTrue(it.record.encode() in tv.records(), "${it.record.encode()} was not kept") }

        merge(tv)
        tv.records().let { there -> kinds.forEach { kind -> kind.ofSource?.encode()?.let { assertTrue(it in there, "$it is lost with the source") } } }
        isOfSources = false
        merge(tv)
        val there = tv.records()
        kinds.forEach { kind ->
            val name = kind.ofProfile?.encode()
            if (kind.isForEver) assertEquals(kind.fields.keys, there[kind.record.encode()])
            else if (name != null) assertTrue(there[name].orEmpty().containsAll(kind.fields.keys), "$name is lost with the profile")
            else assertTrue(!kind.why.isNullOrEmpty() && there[kind.record.encode()].orEmpty().none { phoneSource in it || phoneProfile in it }, kind.record.encode())
        }
        assertEquals(emptySet(), (there.keys - kinds.filter { it.isForEver }.map { it.record.encode() }.toSet()).filter { phoneSource in it || phoneProfile in it }.toSet())
    }
}
