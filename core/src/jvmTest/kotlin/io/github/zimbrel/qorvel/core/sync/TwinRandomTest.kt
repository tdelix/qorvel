package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.device.RecentRemovals
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.POSITION_MS
import io.github.zimbrel.qorvel.core.overlay.ResumeTarget
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal const val TABLET = "c2a9f1d3-6e47-4d0b-9a35-1f8e7b2c4d60"

/**
 * Two or three devices filled each on its own, then used at random and open in any order: in the end all hold the same, and the last thing that
 * someone did of each item is what is left of it, wherever the merges took it. The seeds are fixed; a failure tells its seed and what was done.
 */
class TwinRandomTest {
    @Test
    fun whateverIsDoneAndInWhateverOrderNothingDoneLastIsLost() {
        val checked = mutableMapOf<String, Int>()
        SEEDS.forEach { seed ->
            val household = RandomHousehold(seed)
            try {
                household.live()
            } catch (e: Throwable) {
                throw AssertionError("seed $seed: ${e.message}\n${household.told.joinToString("\n")}", e)
            } finally {
                household.closeDrivers()
            }
            household.checked.forEach { (what, count) -> checked.merge(what, count, Int::plus) }
        }
        // What was drawn is worth something: each rule was put to the test.
        RULES.forEach { rule -> assertTrue(checked.getOrDefault(rule, 0) >= SEEDS.size / 10, "$rule was checked ${checked[rule]} times") }
    }

    private companion object {
        /** The last ones each lost something once. */
        val SEEDS = listOf(33_440); val OLD = listOf(121, 786, 980, 10_348, 12_228, 20_251, 21_054, 23_300, 24_433, 25_419, 25_615, 33_440, 44_190, 54_785, 101_746, 104_770)
        val RULES = listOf("merge", "refusal", "name", "favourite there", "favourite gone", "hidden there", "hidden gone", "hidden left", "movie there", "movie finished", "history there", "history gone", "guide there", "guide gone", "recent out", "recent back", "recent out there", "recent back there")
    }
}

/** One household, all of it drawn from [seed]. The clock goes on with each action: which one came last is never in doubt. */
private class RandomHousehold(seed: Int) : SyncBench() {
    private val random = Random(seed)

    /** Of what each device alone knows: drawn aside, for the rest to stay what each seed drew. */
    private val aside = Random(seed)
    val told = mutableListOf<String>()
    val checked = mutableMapOf<String, Int>()
    private val devices = linkedMapOf<String, JournalBench>()
    private val labels = mutableMapOf<String, String>()
    private val sourceOf = mutableMapOf<String, String>()
    private val profileOf = mutableMapOf<String, String>()
    private val refused = mutableSetOf<Twins>()

    /** What was done of an item, in order, by what it is about: [isThere] when it leaves something, null when the outcome is not told for sure. */
    private inner class Deed(val source: String, val profile: String?, val isThere: Boolean?, val value: Any? = null, val device: String = "") {
        val at = clock.instant
    }

    private val deeds = mutableMapOf<Pair<String, String>, MutableList<Deed>>()

    /** The tags of the additions that someone took out, all those that they saw. */
    private val takenOut = mutableSetOf<String>()
    private val added = mutableMapOf<String, Pair<String, String>>()

    private fun <T> List<T>.any() = this[random.nextInt(size)]

    private fun chance(oneIn: Int) = random.nextInt(oneIn) == 0

    private fun say(what: String) {
        told += what
    }

    private fun label(text: String) = labels.entries.fold(text) { all, (id, name) -> all.replace(id, name) }

    fun live() = test(before = {
        listOf("tv" to tv, "phone" to phone).shuffled(random).forEach { (name, device) -> fill(name, device) }
        repeat(random.nextInt(3)) { act() }
    }) {
        if (chance(2)) {
            val tablet = JournalBench.launch(driver(), clock, io, TABLET, "Tablet")
            fill("tablet", tablet)
            tv.admit(tablet)
            tv.database.keyringQueries.selectLatest().executeAsOne().run { phone.database.keyringQueries.insert(version, epoch, sha256, sealed_, accepted_at) }
            storage.learnFrom(tv)
        }
        repeat(random.nextInt(8, 28)) { act() }
        if (devices.size > 2 && chance(2)) {
            // It says what it did, and never comes back.
            val lost = devices.keys.toList().any()
            openAndCheck(devices.getValue(lost))
            devices -= lost
            say("the $lost opens a last time")
            repeat(random.nextInt(8)) { act() }
        }
        val order = devices.keys.shuffled(random)
        say("the end, in the order $order")
        repeat(4) { order.forEach { openAndCheck(devices.getValue(it)) } }
        check()
    }

    private suspend fun fill(name: String, device: JournalBench) {
        clock.instant += 1.minutes
        devices[name] = device
        device.profiles.ensureDefault()
        val source = device.registry.add("Panel of the $name", SourceAddress("panel.example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        device.sql("UPDATE source SET last_refreshed_at = 1")
        sourceOf[name] = source
        profileOf[name] = device.profiles.current().id
        labels[source] = "S-$name"
        labels[profileOf.getValue(name)] = "P-$name"
    }

    private fun twins(device: JournalBench) = device.run {
        TwinStore(database, secrets, registry, rows, profiles, EpgMatchStore(database, io), hlc, DeviceSettingStore(database, clock), io)
    }

    private fun removals(device: JournalBench) = RecentRemovals(DeviceSettingStore(device.database, clock))

    /** A channel that a profile watched, when it did last, and whether it is among its recent ones still. */
    private class Line(val at: Long, val isShown: Boolean)

    /** What each profile of [device] watched. */
    private fun recent(device: JournalBench): Map<Pair<String, Channel>, Line> = device.database.profileQueries.selectAll().executeAsList().flatMap { profile ->
        val out = removals(device).of(profile.id)
        device.database.historyQueries.selectLatest(profile.id, Long.MAX_VALUE).executeAsList().map { row ->
            Channel(row.source_id, row.channel_key).let { (profile.id to it) to Line(row.watched_at, it !in out) }
        }
    }.toMap()

    /** Whether [place] shows what [sides] had: a line of its own that has the date of one that goes there is a copy of it, which another device told. */
    private fun isShownBy(sides: Map<Pair<String, Channel>, Line>, place: Pair<String, Channel>): Boolean =
        sides.any { (its, line) -> line.isShown && (its != place || (sides - place).values.none { it.at == line.at }) }

    private suspend fun merge(device: JournalBench, twins: Twins): TwinMerge {
        val before = recent(device).entries.groupBy({ (its, _) ->
            val (profile, channel) = its
            (if (profile == twins.goneId) twins.keptId else profile) to (if (channel.sourceId == twins.goneId) Channel(twins.keptId, channel.key) else channel)
        }, { it.toPair() }).mapValues { it.value.toMap() }
        val outcome = twins(device).run { if (twins is TwinSources) merge(twins) else merge(twins as TwinProfiles) }
        assertEquals(before.mapValues { (place, sides) -> isShownBy(sides, place) }, recent(device).mapValues { it.value.isShown }, label("the recent ones once $twins are merged"))
        before.forEach { (place, sides) -> if (sides.values.any { !it.isShown }) count(if (isShownBy(sides, place)) "recent back" else "recent out") }
        return outcome
    }

    /** What [device] showed among its recent ones it shows still, wherever others took it, and what it took out is out unless something later came. */
    private suspend fun openAndCheck(device: JournalBench, time: Duration = 5.seconds) {
        val before = recent(device)
        trace.clear()
        open(device, time)
        val there = device.registry.all().mapTo(HashSet()) { it.id } + device.profiles.all().map { it.id }
        val sidesOf = before.entries.groupBy({ (its, _) ->
            val (profile, channel) = its
            (endOf(profile, there) ?: return@groupBy null) to Channel(endOf(channel.sourceId, there) ?: return@groupBy null, channel.key)
        }, { it.toPair() }).mapValues { it.value.toMap() }
        recent(device).forEach { (place, line) ->
            val sides = sidesOf[place] ?: return@forEach
            val isShown = isShownBy(sides, place)
            if (!isShown && line.at > sides.values.maxOf { it.at }) return@forEach
            assertEquals(isShown, line.isShown, label("$place among the recent ones, of ${sides.map { it.key to it.value.at }} at ${line.at}\n" + trace.joinToString("\n")))
            if (sides.keys != setOf(place) && sides.values.any { !it.isShown }) count(if (isShown) "recent back there" else "recent out there")
        }
    }

    private suspend fun act() {
        clock.instant += if (chance(12)) 31.days else if (chance(4)) random.nextInt(1, 30).hours else random.nextInt(1, 90).seconds
        val name = devices.keys.toList().any()
        val device = devices.getValue(name)
        val source = device.registry.all().map { it.id }.any()
        val profile = device.profiles.all().map { it.id }.any()
        val key = listOf("a", "b").any()
        val channel = Channel(source, key)
        val movie = "m/$key"
        // One that nothing else is about, often enough to be in several places at once.
        if (aside.nextInt(2) == 0) {
            device.history.add(profile, Channel(source, "c"), 1.minutes)
            clock.instant += 1.seconds
        }
        val at = "${clock.instant} $name"
        recent(device).filterValues { it.isShown }.keys.randomOrNull(aside)?.takeIf { aside.nextInt(3) == 0 }?.let { (its, shown) ->
            removals(device).add(its, listOf(shown))
            say(label("$at: $its takes $shown out of the recent ones"))
        }
        fun note(kind: String, item: String, isThere: Boolean?, value: Any? = null, ofHousehold: Boolean = false) {
            deeds.getOrPut(kind to item) { mutableListOf() } += Deed(source, profile.takeUnless { ofHousehold }, isThere, value, name)
            say(label("$at: $kind $item of $source/$profile ${value ?: ""} ${if (isThere == false) "gone" else ""}"))
        }
        when (random.nextInt(23)) {
            0, 1 -> {
                val text = if (chance(3)) null else "Name ${told.size}"
                device.editor.profile(profile).correctChannel(Delivered(channel, "Delivered"), GroupCorrection.Name(text))!!.issued()
                note("name", key, text != null, text, ofHousehold = true)
            }
            2, 3, 4, 5 -> {
                val isFavourite = chance(2)
                val editor = device.editor.profile(profile)
                val kind = if (isFavourite) "favourite" else "hidden"
                val standing = standing(device, isFavourite, key)
                if (standing.isEmpty()) {
                    (if (isFavourite) editor.addFavourite(Delivered(channel, "Delivered")) else editor.hide(Delivered(channel, "Delivered"))).issued()
                    standing(device, isFavourite, key).forEach { added[it] = kind to key }
                    note(kind, key, true)
                } else {
                    // Someone who does not want it any more takes it out wherever they see it.
                    device.profiles.all().forEach { its ->
                        val channels = device.registry.all().map { Channel(it.id, key) }
                        device.editor.profile(its.id).run { if (isFavourite) removeFavourites(channels).issued() else show(channels)!!.issued() }
                    }
                    takenOut += standing
                    note(kind, key, false)
                    // Of each place, those that it was not in as well.
                    device.profiles.all().forEach { its -> device.registry.all().forEach { deeds.getValue(kind to key) += Deed(it.id, its.id, false) } }
                }
            }
            6, 7, 8 -> if (device.movies.read(profile, source, movie) == null || chance(2)) {
                device.movies.write(profile, source, movie, 1_000L + told.size, 60_000)
                note("movie", key, true, 1_000L + told.size)
            } else {
                // One that was never told of leaves nothing to say that it was watched to its end.
                val record = SharedRecord.Resume(profile, ResumeTarget.Movie(source, movie)).encode()
                val isTold = device.database.overlayFieldQueries.selectField(record, POSITION_MS).executeAsOneOrNull() != null
                device.movies.clear(profile, source, movie)
                note("movie", key, if (isTold) false else null)
            }
            9 -> {
                device.history.add(profile, channel, 1.minutes)
                note("history", key, true, clock.instant.toEpochMilliseconds())
            }
            10 -> {
                val guide = device.guides.add("https://example.invalid/fictive-${told.size}.xml")
                device.guides.link(source, guide, GuideOrigin.MANUAL)
                note("guide", guide, true, ofHousehold = true)
            }
            16 -> device.guides.all().ifEmpty { null }?.any()?.let { guide ->
                val linked = device.registry.all().filter { its -> device.guides.guidesOf(its.id).any { it.guideId == guide.id } }
                if (linked.isEmpty()) {
                    // Unlinked and linked again before either is told, it is told as nothing: a removal made elsewhere then holds.
                    val isOther = device.waiting().none { it.endsWith("${guide.id} +") }
                    device.guides.link(source, guide.id, GuideOrigin.MANUAL)
                    note("guide", guide.id, if (isOther) true else null, ofHousehold = true)
                } else {
                    linked.forEach { device.guides.unlink(it.id, guide.id) }
                    note("guide", guide.id, false, ofHousehold = true)
                    device.registry.all().forEach { deeds.getValue("guide" to guide.id) += Deed(it.id, null, false, device = name) }
                }
            }
            17 -> {
                device.history.clear(profile)
                say(label("$at: $profile forgets what it watched"))
                listOf("a", "b").forEach { its -> labels.keys.filter { it in sourceOf.values }.forEach { deeds.getOrPut("history" to its) { mutableListOf() } += Deed(it, profile, false) } }
            }
            18 -> {
                val former = backups.lastOrNull()
                if (former == null || chance(2)) {
                    backups += SharedStateReader(device.database, device.secrets, SettingRegistry.ALL, io).read {}.first.run { ReceivedRecords(fields, entries) }
                    say("$at: a backup")
                } else {
                    assertTrue(device.receiver.receive(former, isToBeTold = true))
                    say("$at: takes the last backup")
                }
            }
            11, 12, 13 -> twins(device).proposed().ifEmpty { null }?.any()?.let { twins ->
                if (chance(4)) {
                    twins(device).refuse(twins).issued()
                    refused += twins
                    say(label("$at: refuses $twins"))
                } else {
                    assertEquals(TwinMerge.DONE, merge(device, twins))
                    parents[twins.goneId] = parents[twins.goneId].orEmpty() + twins.keptId
                    mergedAt.getOrPut(twins.goneId) { clock.instant }
                    say(label("$at: merges $twins"))
                }
            }
            14 -> {
                device.sql("UPDATE snapshot_read SET entry_count = 2001")
                val before = storage.snapshots.size
                openAndCheck(device)
                if (storage.snapshots.size > before) storage.purged = storage.snapshots.last().position.toInt()
                say("$at: open, ${if (storage.snapshots.size > before) "publishes the state of the vault, and the journal goes" else "nothing to publish"}")
            }
            15 -> {
                // The answer is lost, not what was sent.
                storage.after = { request -> if (request == FakeStorage.APPEND) throw StorageException().also { storage.after = {} } }
                openAndCheck(device, 20.seconds)
                storage.after = {}
                say("$at: open, an answer is lost")
            }
            else -> {
                openAndCheck(device)
                say("$at: open")
            }
        }
    }

    /** The additions of [key] that this device shows, in any of its profiles and of its sources. */
    private suspend fun standing(device: JournalBench, isFavourite: Boolean, key: String): List<String> {
        val sources = device.registry.all().map { it.id }
        return device.profiles.all().flatMap { profile ->
            val record = if (isFavourite) OverlayRecord.Favourites(profile.id) else OverlayRecord.Hidden(profile.id)
            sources.flatMap { device.texts("SELECT tag FROM overlay_set WHERE removed_at IS NULL AND record_id = '${record.encode()}' AND element = '${Channel(it, key).encode()}'") }
        }
    }

    /** What each source and each profile was merged into, by one device or by more. */
    private val parents = mutableMapOf<String, Set<String>>()
    private val mergedAt = mutableMapOf<String, Instant>()
    private val backups = mutableListOf<ReceivedRecords>()

    /** Where what was of [id] is in the end, null when two devices took it to different places. */
    private fun endOf(id: String, there: Set<String>): String? {
        if (id in there) return id
        return parents[id].orEmpty().map { endOf(it, there) }.distinct().singleOrNull()
    }

    private fun count(rule: String) = checked.merge(rule, 1, Int::plus)

    /** Nothing reads the length of a movie that was watched to its end, nor on which device: they are not the same everywhere when two devices wrote them at once. */
    private fun List<String>.withoutRemainsOfMovies(): Set<String> {
        val finished = filter { " $POSITION_MS ${OverlayValue.Cleared} " in it }.map { it.substringBefore(' ') }.toSet()
        return filterNot { it.substringBefore(' ') in finished && " $POSITION_MS " !in it }.toSet()
    }

    private suspend fun check() {
        val shared = devices.mapValues { (_, device) -> device.shared().map(::label).withoutRemainsOfMovies() }
        val (first, reference) = shared.entries.first()
        shared.forEach { (name, state) ->
            assertEquals(emptySet<String>() to emptySet(), (reference - state) to (state - reference), "on the $first alone, then on the $name alone")
            assertEquals(emptySet(), devices.getValue(name).waiting().map(::label).toSet(), "still waits on the $name")
        }
        val device = devices.values.first()
        val sources = device.registry.all().map { it.id }.toSet()
        val profiles = device.profiles.all().map { it.id }.toSet()
        (sourceOf.values + profileOf.values).forEach { id ->
            assertEquals(id in parents, id !in sources && id !in profiles, label("$id is there, or was merged"))
            if (id in parents) count("merge")
        }
        assertTrue((sources + profiles).all { it in labels }, "one that nobody added is there")
        val proposed = twins(device).proposed()
        devices.values.forEach { assertEquals(proposed, twins(it).proposed()) }
        refused.filter { it.keptId in sources + profiles && it.goneId in sources + profiles }.forEach {
            assertTrue(it !in proposed, label("$it is proposed again"))
            count("refusal")
        }
        deeds.forEach { (what, done) -> check(what.first, what.second, done, device, sources, profiles) }
    }

    /** Of one item: what was done to it in each place that ends in the same one is one story. */
    private suspend fun check(kind: String, key: String, done: List<Deed>, device: JournalBench, sources: Set<String>, profiles: Set<String>) {
        val stories = done.groupBy { deed -> endOf(deed.source, sources) to deed.profile?.let { endOf(it, profiles) ?: return@groupBy null } }
        if (stories.keys.any { it?.first == null }) return
        stories.forEach { (place, story) ->
            val (source, profile) = place!!
            // Hidden in the source that goes, a channel is not in the one that stays.
            val last = story.lastOrNull { kind != "hidden" || it.source == source } ?: Deed(source!!, profile, isThere = null, device = "none")
            val channel = Channel(source!!, key)
            val where = label("$kind $key of $source/$profile")
            when (kind) {
                "name" -> assertEquals(last.value, device.editor.household.channel(channel).name, where).also { count(kind) }
                "history" -> {
                    val watched = device.texts("SELECT watched_at FROM history WHERE profile_id = '$profile' AND source_id = '$source' AND channel_key = '$key'")
                    if (last.isThere == true) {
                        assertEquals(listOf("${last.value}"), watched, where)
                        count("history there")
                    } else if (last.profile == profile && story.any { it.isThere == true } && story.all { it.profile == last.profile || mergedAt.getValue(it.profile!!) < last.at }) {
                        assertEquals(emptyList(), watched, "$where was forgotten")
                        count("history gone")
                    }
                }
                "guide" -> {
                    val isLinked = device.guides.guidesOf(source).any { it.guideId == key }
                    if (last.isThere == true) {
                        assertTrue(isLinked, "$where is lost")
                        count("guide there")
                    } else if (last.isThere == false && story.all { it.device == last.device }) {
                        // Whoever unlinks it knew of all the links.
                        assertTrue(!isLinked, "$where was unlinked last and is back")
                        count("guide gone")
                    }
                }
                "movie" -> when (last.isThere) {
                    null -> Unit
                    true -> assertEquals(last.value, device.movies.read(profile!!, source, "m/$key")?.positionMs, where).also { count("movie there") }
                    false -> assertEquals(null, device.movies.read(profile!!, source, "m/$key"), where).also { count("movie finished") }
                }
                else -> {
                    val isThere = device.editor.profile(profile!!).run { if (kind == "favourite") favourites() else hidden() }.contains(channel)
                    // Taken out in every place at once: one that is of several is not told apart here.
                    if (last.isThere == null) {
                        assertTrue(!isThere, "$where was hidden in what went")
                        count("hidden left")
                    } else if (last.isThere == true) {
                        assertTrue(isThere, "$where was added last and is lost")
                        count("$kind there")
                    } else if (added.filterValues { it == kind to key }.keys.all { it in takenOut }) {
                        assertTrue(!isThere, "$where was taken out last and is back")
                        count("$kind gone")
                    }
                }
            }
        }
    }
}
