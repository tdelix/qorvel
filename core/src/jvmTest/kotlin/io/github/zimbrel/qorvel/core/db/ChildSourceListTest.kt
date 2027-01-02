package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.export.ChannelListExport
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlaySetEntry
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderItem
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.ReceivedRecords
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** What a child's profile is shown of the sources that a parent refused, in the one list of them all and in the lists of each. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChildSourceListTest {
    private val driver = RecordingDriver(inMemoryDriver())
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private lateinit var device: JournalBench
    private var isListPerSource = false
    private val lists by lazy { EffectiveListStore(device.database, device.secrets, io, isListPerSource = isListPerSource) }
    private var at = 1_000L

    @AfterTest
    fun closeDriver() = driver.close()

    /** Two sources that a child and an adult have, each with two channels and one of them hidden by nobody. */
    private fun test(isListPerSource: Boolean = false, body: suspend TestScope.() -> Unit) = testScope.runTest {
        this@ChildSourceListTest.isListPerSource = isListPerSource
        device = JournalBench.launch(driver, SettableClock(), io)
        listOf(ADULT to 0L, CHILD to 1L).forEach { (id, isChild) -> profile(id, isChild) }
        listOf(S, T).forEachIndexed { rank, id -> source(id, rank) }
        body()
    }

    private fun source(id: String, rank: Int) {
        device.database.sourceQueries.insert(id, SourceType.M3U, "Source $id", null, "http", "", null, rank.toLong(), 1)
    }

    private suspend fun import(id: String, vararg keys: String) {
        ChannelStore(device.database, device.secrets, io).replaceCache(id, listOf(ReadCategory("g", "Group $id", 0)), keys.map { ReadChannel(it, "Name $it", groupKey = "g", stream = StreamRef.ProviderId(it)) })
        keys.forEach { device.database.channelQueries.updateClassification("FR", null, "news", null, 0L, id, it) }
        device.database.classificationDueQueries.deleteBySource(id)
    }

    private suspend fun filled() {
        import(S, "s1", "s2")
        import(T, "t1", "t2")
    }

    private suspend fun receive(record: String, vararg fields: Pair<String, Any?>, entries: List<Pair<String, String>> = emptyList()) {
        at++
        fun valueOf(value: Any?) = when (value) {
            null -> OverlayValue.Cleared
            is String -> OverlayValue.Text(value)
            else -> OverlayValue.Integer((value as Number).toLong())
        }
        val hlc = Hlc(at, 0, "parent")
        device.receiver.receive(ReceivedRecords(fields.map { (field, value) -> OverlayField(record, field, valueOf(value), hlc) }, entries.map { (set, element) -> OverlaySetEntry(set, element, hlc, null) }))
    }

    private suspend fun profile(id: String, isChild: Long) = receive("profile/$id", "name" to id, "is_child" to isChild, "created_at" to 1)

    private suspend fun answer(source: String, isAllowed: Boolean) = receive("child_sources/$CHILD", "allowed/$source" to if (isAllowed) 1 else 0)

    /** That each source is allowed, for a device where nobody is shown what no parent answered about. */
    private suspend fun allowAll() = listOf(S, T).forEach { answer(it, isAllowed = true) }

    private suspend fun make() {
        repeat(20) {
            val due = lists.outdated().firstOrNull() ?: return
            lists.compute(due.profileId, due.sourceId)
        }
        error("Always another list to make")
    }

    /** All that shows to [profile], by whatever group, and by the lists in place alone. */
    private suspend fun shown(profile: String): Set<String> = sourcesOfLists().flatMapTo(HashSet()) { source ->
        ListGrouping.entries.flatMap { grouping -> lists.read(profile, grouping, sourceId = source)?.groups.orEmpty().flatMap { it.channels } }.map { it.key }
    }

    private fun sourcesOfLists() = if (isListPerSource) listOf(S, T) else listOf(ALL_SOURCES)

    private suspend fun groups(profile: String, source: String = ALL_SOURCES) = assertNotNull(lists.read(profile, ListGrouping.PROVIDER, sourceId = source)).groups.map { it.name ?: it.container.encode() }

    private fun inPlace(profile: String) = device.database.effectiveListQueries.selectLists(profile).executeAsList().filter { it.list_id != null }.map { it.source_id }

    private fun channel(source: String, key: String) = Delivered(Channel(source, key), "Name $key")

    @Test
    fun aRefusedSourceIsNowhereInTheListOfAChildAndWholeInThatOfTheAdultMadeNext() = test {
        filled()
        device.editor.profile(CHILD).addFavourite(channel(T, "t1")).issued()
        device.editor.profile(CHILD).createGroup("Mine", "V", listOf(channel(T, "t1"), channel(S, "s1")))
        answer(T, isAllowed = false)

        assertTrue(lists.compute(CHILD))
        assertTrue(lists.compute(ADULT))

        assertEquals(setOf("s1", "s2"), shown(CHILD))
        assertEquals(listOf("Mine", "Group $S"), groups(CHILD))
        assertEquals(emptyList(), lists.variantsOf(CHILD, Channel(T, "t1")))
        assertEquals(setOf("s1", "s2", "t1", "t2"), shown(ADULT))
    }

    /** What a list is made from is kept in memory for the next one. */
    @Test
    fun aChildDoesNotTakeASourceFromTheListOfTheAdultMadeBefore() = test {
        filled()
        answer(T, isAllowed = false)
        backgroundScope.launch { lists.follow(ADULT).collect {} }
        runCurrent()

        make()

        assertEquals(setOf("s1", "s2"), shown(CHILD))
        assertEquals(setOf("s1", "s2", "t1", "t2"), shown(ADULT))
    }

    @Test
    fun aRefusedSourceIsNoLongerReadableFromTheTransactionThatWritesTheRefusal() = test {
        filled()
        make()
        val seen = mutableListOf<Set<String>?>()
        backgroundScope.launch { lists.follow(CHILD).collect { all -> seen += all?.getValue(ListGrouping.PROVIDER)?.groups?.flatMap { it.channels }?.map { it.key }?.toSet() } }
        runCurrent()

        answer(T, isAllowed = false)

        assertEquals(emptyList(), inPlace(CHILD))
        assertEquals(listOf(ALL_SOURCES), inPlace(ADULT))
        assertNull(lists.lines(CHILD))
        runCurrent()
        make()
        runCurrent()
        assertEquals(listOf(setOf("s1", "s2", "t1", "t2"), null, setOf("s1", "s2")), seen)
        assertEquals(setOf("s1", "s2", "t1", "t2"), shown(ADULT))
    }

    /** The list stays while another is made: nothing in it is to be taken from the child. */
    @Test
    fun aYesOrASecondNoLeavesTheListInPlaceUntilAnotherOneIsThere() = test {
        filled()
        answer(T, isAllowed = false)
        make()

        answer(T, isAllowed = false)
        assertEquals(listOf(ALL_SOURCES), inPlace(CHILD))
        make()
        answer(T, isAllowed = true)
        assertEquals(listOf(ALL_SOURCES), inPlace(CHILD))
        assertEquals(setOf("s1", "s2"), shown(CHILD))
        make()

        assertEquals(setOf("s1", "s2", "t1", "t2"), shown(CHILD))
    }

    @Test
    fun aSourceThatWaitsForAParentIsNotShownAndOneWithoutAnyMarkIsAsLongAsThereIsOneList() = test {
        filled()
        make()
        assertEquals(setOf("s1", "s2", "t1", "t2"), shown(CHILD))

        receive("child_sources/$CHILD", "sources_set" to "", "allowed/$S" to 1)
        assertEquals(emptyList(), inPlace(CHILD))
        make()

        assertEquals(setOf("s1", "s2"), shown(CHILD))
    }

    @Test
    fun aRefusedSourceMergedIntoAnAllowedOneClosesIt() = test {
        filled()
        answer(T, isAllowed = false)
        answer(S, isAllowed = true)
        make()
        assertEquals(setOf("s1", "s2"), shown(CHILD))

        receive("source_twins/$S", "merged/$T" to 1, entries = listOf("deleted_sources" to T))

        assertEquals(emptyList(), inPlace(CHILD))
        make()
        assertEquals(emptySet(), shown(CHILD))
        assertEquals(setOf("s1", "s2"), shown(ADULT))
        answer(S, isAllowed = true)
        make()
        assertEquals(setOf("s1", "s2"), shown(CHILD), "a parent said yes since")
    }

    @Test
    fun theRefusalsOfAChildThatWasMergedStandInTheProfileThatStays() = test {
        filled()
        make()
        receive("child_sources/twin", "allowed/$T" to 0)

        receive("profile_twins/$CHILD", "merged/twin" to 1, entries = listOf("deleted_profiles" to "twin"))
        assertEquals(emptyList(), inPlace(CHILD))
        make()

        assertEquals(setOf("s1", "s2"), shown(CHILD))
    }

    @Test
    fun theListOfAnAdultIsNotLeftToTheChildItBecomes() = test {
        filled()
        receive("child_sources/$ADULT", "allowed/$T" to 0)
        make()
        assertEquals(setOf("s1", "s2", "t1", "t2"), shown(ADULT))

        profile(ADULT, isChild = 1)

        assertEquals(emptyList(), inPlace(ADULT))
        make()
        assertEquals(setOf("s1", "s2"), shown(ADULT))
        profile(ADULT, isChild = 0)
        assertEquals(ListKey(ADULT, ALL_SOURCES), lists.outdated().single())
        make()
        assertEquals(setOf("s1", "s2", "t1", "t2"), shown(ADULT))
    }

    @Test
    fun everyListOfASourceIsLeftAsideOnceItsProfileBecomesAChild() = test(isListPerSource = true) {
        filled()
        make()
        assertEquals(listOf(S, T), inPlace(ADULT))

        profile(ADULT, isChild = 1)

        assertEquals(emptyList(), inPlace(ADULT))
        make()
        assertEquals(emptySet(), shown(ADULT), "nobody answered")
        profile(ADULT, isChild = 0)
        assertEquals(setOf(ListKey(ADULT, S), ListKey(ADULT, T)), lists.outdated().toSet())
    }

    /** Another field of a profile has nothing made again. */
    @Test
    fun aProfileThatStaysWhatItIsKeepsItsLists() = test {
        filled()
        make()

        receive("profile/$CHILD", "name" to "Zoé")

        assertEquals(emptyList(), lists.outdated())
    }

    @Test
    fun theListOfASourceThatIsNotAllowedIsInPlaceAndEmpty() = test(isListPerSource = true) {
        filled()
        allowAll()
        device.editor.profile(CHILD).createGroup("Mine", "V")
        make()
        assertEquals(setOf("s1", "s2", "t1", "t2"), shown(CHILD))

        answer(T, isAllowed = false)
        assertEquals(listOf(S), inPlace(CHILD), "that of the other source shows nothing of it")
        make()

        assertEquals(setOf("s1", "s2"), shown(CHILD))
        assertEquals(emptyList(), groups(CHILD, T))
        assertEquals(setOf("s1", "s2", "t1", "t2"), shown(ADULT))
        answer(T, isAllowed = true)
        make()
        assertEquals(setOf("s1", "s2", "t1", "t2"), shown(CHILD))
    }

    @Test
    fun aSourceAddedSinceIsNotShownToAChildThatIsSettled() = test {
        filled()
        receive("child_sources/$CHILD", "sources_set" to "", "allowed/$S" to 1, "allowed/$T" to 1)
        make()

        source("n", 0)
        import("n", "n1")
        make()

        assertEquals(setOf("s1", "s2", "t1", "t2"), shown(CHILD))
        assertEquals(setOf("s1", "s2", "t1", "t2", "n1"), shown(ADULT))
    }

    /** Everything that is read of the sources beside the list of the profile, by whom it is read. */
    private suspend fun saidBeside(profile: String): Map<String, Set<String>> {
        val outside = StringBuilder().also { ChannelListExport(device.database, io, isListPerSource = isListPerSource).write(profile, pass = null, it) }.toString()
        return mapOf(
            "reminders" to reminders().follow(profile, "fr").first().map { it.channel.sourceId + it.title },
            "due" to reminders().due(profile, "fr").first().map { it.channel.sourceId + it.title },
            "hidden" to lists.followHidden(profile).first().map { "${it.item.encode()} ${it.name}" },
            "hidden with" to lists.hiddenWith(profile, lists.hidden(profile)).map { it.encode() },
            "origins" to lists.origins(profile).keys.map { it.encode() },
            "gaps" to guides().gaps(profile, showsAdults = false).first().let { it.unmatched + it.chosen.keys }.map { it.encode() },
            "proposals" to renames().follow(profile).first().map { it.goneName },
            "export" to outside.lines().drop(1).filter { it.isNotEmpty() },
            "playlists" to assertNotNull(lists.read(profile, ListGrouping.PROVIDER, sourceId = sourcesOfLists().first())).playlists.flatMap { it.channels }.map { "${it.number} ${it.channel.encode()} ${it.name}" },
        ).mapValues { it.value.toSet() }
    }

    private fun reminders() = ReminderStore(device.database, device.clock, buildTime = FIXED_INSTANT - 1.days, io, isListPerSource = isListPerSource)

    private fun guides() = EpgMatchStore(device.database, io, isListPerSource = isListPerSource)

    private fun renames() = RenameProposalStore(device.database, device.secrets, io, isListPerSource)

    /** Each source has a channel that is gone, in a playlist and organised, one hidden, one with a reminder that is on and one without a guide. */
    private suspend fun filledBeside() {
        listOf(S, T).forEach { id ->
            import(id, "$id-gone", "${id}1", "${id}2")
            device.sql("INSERT INTO epg_source (id, host, url_cipher, offset_minutes, refresh_interval_ms, created_at, updated_at) VALUES ('g-$id', 'example.invalid', x'00', 0, 0, 1, 1)")
            device.sql("INSERT INTO epg_channel (epg_source_id, xmltv_id, display_names) VALUES ('g-$id', 'x', 'Guide of $id')")
            device.sql("INSERT INTO source_epg (source_id, epg_source_id, origin) VALUES ('$id', 'g-$id', 'MANUAL')")
        }
        listOf(CHILD, ADULT).forEach { profile ->
            val mine = device.editor.profile(profile)
            mine.playlists.create("Evening", listOf(T, S).flatMap { listOf(channel(it, "$it-gone"), channel(it, "${it}1")) })
            listOf(S, T).forEach { id ->
                mine.hide(channel(id, "${id}2")).issued()
                mine.hide(Delivered(ProviderGroup(id, "lost"), "Lost of $id")).issued()
                val now = device.clock.instant
                assertEquals(ReminderEnd.DONE, reminders().add(profile, Channel(id, "${id}1"), ListedProgramme(now, now + 1.hours, "Film of $id")))
            }
        }
        listOf(S, T).forEach { id ->
            import(id, "${id}1", "${id}2")
            device.sql("UPDATE source SET last_refreshed_at = 1")
            device.database.renameProposalQueries.insert(id, Channel(id, "$id-gone").encode(), Channel(id, "${id}1").encode(), "Gone of $id", "Name ${id}1", "NAME", 1, 1)
        }
    }

    @Test
    fun nothingThatIsReadBesideTheListTellsAChildOfARefusedSource() = beside(isListPerSource = false)

    @Test
    fun norWithAListForEachSource() = beside(isListPerSource = true)

    private fun beside(isListPerSource: Boolean) = test(isListPerSource) {
        filledBeside()
        allowAll()
        make()
        val before = saidBeside(CHILD)
        assertEquals(before.keys, among(before), "$before")

        answer(T, isAllowed = false)
        make()

        val after = saidBeside(CHILD)
        assertEquals(emptySet(), among(after), "$after")
        assertEquals(before.mapValues { (_, its) -> its.filterNot { ofT.containsMatchIn(it) }.toSet() }, after, "the other source keeps all it had, the numbers of its channels too")
        assertEquals(before.keys, among(saidBeside(ADULT)))

        answer(T, isAllowed = true)
        make()
        assertEquals(before, saidBeside(CHILD), "it is all there again")
    }

    /** What names the source [T] in what is read beside the list. */
    private val ofT = Regex("(?i)\\bt1|\\bt2|t-gone|tFilm|/t/|of t\\b|source t\\b")

    private fun among(said: Map<String, Set<String>>) = said.filterValues { its -> its.any { ofT.containsMatchIn(it) } }.keys

    /** With a list for each source, a child waits for a parent to answer: as a refusal, wherever the source would be told of. */
    @Test
    fun norOfOneThatNobodyAnsweredAboutWithAListForEachSource() = test(isListPerSource = true) {
        filledBeside()
        answer(S, isAllowed = true)
        make()

        val said = saidBeside(CHILD)

        assertEquals(emptySet(), among(said), "$said")
        assertEquals(said.keys, said.filterValues { it.isNotEmpty() }.keys, "all that is of the other source")
        assertEquals(said.keys, among(saidBeside(ADULT)))
    }

    /** As an app that knows nothing of the refusals leaves it: the row is there, the list was not made again for it. */
    private fun refusedBefore(source: String) =
        device.database.overlayFieldQueries.replace("child_sources/$CHILD", "allowed/$source", null, 0, ++at, 0, "parent", null, null)

    @Test
    fun aRefusalThatAnOlderAppKeptIsHeldToAsTheDatabaseIsOpened() = test {
        filled()
        make()
        refusedBefore(T)
        assertEquals(emptyList(), lists.outdated(), "nothing asks for another list")
        assertEquals(setOf("s1", "s2", "t1", "t2"), shown(CHILD))

        device.database.withdrawClosedLists()

        assertEquals(emptyList(), inPlace(CHILD))
        assertEquals(listOf(ALL_SOURCES), inPlace(ADULT))
        make()
        assertEquals(setOf("s1", "s2"), shown(CHILD))
        device.database.withdrawClosedLists()
        assertEquals(listOf(ALL_SOURCES), inPlace(CHILD), "once is enough")
    }

    /** That of all the sources together stays until the first of the others is made. */
    @Test
    fun norDoesTheListOfAllTheSourcesOutliveTheRefusalOnceThereIsOneForEach() = test {
        filled()
        make()
        refusedBefore(T)

        device.database.withdrawClosedLists(isListPerSource = true)

        assertEquals(emptyList(), inPlace(CHILD))
        assertNull(lists.lines(CHILD))
        assertEquals(listOf(ALL_SOURCES), inPlace(ADULT))
    }

    /** Nothing of the source shows in the list, which stays where it is: the playlists read with it say what is missing all the same. */
    @Test
    fun aMissingChannelOfARefusedSourceLeavesThePlaylistBeforeAnyListIsMadeAgain() = test {
        filledBeside()
        import(T)
        allowAll()
        make()
        val seen = mutableListOf<List<Channel>?>()
        backgroundScope.launch { lists.follow(CHILD).collect { all -> seen += all?.getValue(ListGrouping.PROVIDER)?.playlists?.single()?.channels?.map { it.channel } } }
        runCurrent()
        assertEquals(listOf("t-gone", "t1", "s-gone", "s1"), seen.last()?.map { it.key })

        answer(T, isAllowed = false)
        runCurrent()

        assertEquals(listOf("s-gone", "s1"), seen.last()?.map { it.key })
        assertEquals(listOf(ALL_SOURCES), inPlace(CHILD))
    }

    /** They are followed: nothing else than the refusal comes to have them read again. */
    @Test
    fun whatIsFollowedBesideTheListGoesWithTheRefusalItself() = test {
        filledBeside()
        allowAll()
        make()
        val told = HashMap<String, List<String>>()
        backgroundScope.launch { reminders().follow(CHILD, "fr").collect { all -> told["reminders"] = all.map { it.channel.sourceId } } }
        backgroundScope.launch { reminders().due(CHILD, "fr").collect { all -> told["due"] = all.map { it.channel.sourceId } } }
        backgroundScope.launch { lists.followHidden(CHILD).collect { all -> told["hidden"] = all.map { (it.item as ProviderItem).sourceId }.distinct() } }
        backgroundScope.launch { guides().gaps(CHILD, showsAdults = false).collect { gaps -> told["gaps"] = gaps.unmatched.map { it.sourceId }.distinct() } }
        backgroundScope.launch { renames().follow(CHILD).collect { all -> told["proposals"] = all.map { it.gone.sourceId } } }
        runCurrent()
        assertEquals(setOf(listOf(S, T)), told.values.map { it.sorted() }.toSet(), "$told")

        answer(T, isAllowed = false)
        runCurrent()

        assertEquals(setOf(listOf(S)), told.values.toSet(), "$told")
        assertEquals(5, told.size)
    }

    /** Another device may tell of a source before it is here, or of one that never comes: what was organised of it is not to be told as missing. */
    @Test
    fun aRefusedSourceThatIsNotOnThisDeviceIsNotToldAsMissing() = test {
        elsewhereOrganised()
        make()
        listOf(ADULT, CHILD).forEach { assertEquals(setOf("playlists", "hidden"), elsewhereSaid(it), it) }

        answer(ELSEWHERE, isAllowed = false)
        make()

        assertEquals(emptySet(), elsewhereSaid(CHILD))
        assertEquals(setOf("playlists", "hidden"), elsewhereSaid(ADULT))
        answer(ELSEWHERE, isAllowed = true)
        make()
        assertEquals(setOf("playlists", "hidden"), elsewhereSaid(CHILD))
    }

    @Test
    fun norIsOneThatAParentIsStillToAnswerAbout() = test {
        elsewhereOrganised()
        receive("child_sources/$CHILD", "sources_set" to "", "allowed/$S" to 1, "allowed/$T" to 1)
        make()

        assertEquals(emptySet(), elsewhereSaid(CHILD))
        assertEquals(setOf("s1", "s2", "t1", "t2"), shown(CHILD))
        assertEquals(setOf("playlists", "hidden"), elsewhereSaid(ADULT))
    }

    /** A source that this device does not have, of which each profile has a channel in a playlist and one hidden. No reminder is kept of a source that is not here. */
    private suspend fun elsewhereOrganised() {
        filled()
        listOf(CHILD, ADULT).forEach { profile ->
            val mine = device.editor.profile(profile)
            mine.playlists.create("Evening", listOf(channel(ELSEWHERE, "e1"), channel(S, "s1")))
            mine.hide(channel(ELSEWHERE, "e2")).issued()
        }
    }

    private suspend fun elsewhereSaid(profile: String): Set<String> = setOfNotNull(
        "playlists".takeIf { assertNotNull(lists.read(profile, ListGrouping.PROVIDER)).playlists.single().channels.any { it.channel.sourceId == ELSEWHERE } },
        "hidden".takeIf { lists.followHidden(profile).first().any { (it.item as? ProviderItem)?.sourceId == ELSEWHERE } },
    )

    private companion object {
        const val ADULT = "adult"
        const val CHILD = "child"
        const val S = "s"
        const val T = "t"
        const val ELSEWHERE = "elsewhere"
    }
}
