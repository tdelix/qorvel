package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The cases of spec/sync/merge-v1.json, which every implementation of the merge is to answer alike. */
class MergeCasesTest {
    private val cases = Json.parseToJsonElement(MERGE_CASES).jsonObject

    @Test
    fun theVersionIsTheOneThisCodeMerges() = assertEquals(1, cases.getValue("version").jsonPrimitive.int)

    // --- clocks

    @Test
    fun theClocksAreWrittenReadAndOrderedAsToldThere() {
        val clocks = cases.part("clocks")
        clocks.each("texts") { case ->
            val clock = Hlc(case.long("time"), case.long("counter").toInt(), case.text("device"))
            assertEquals(case.text("text"), clock.encode())
            assertEquals(clock, Hlc.decode(case.text("text")))
        }
        val ascending = clocks.texts("ascending")
        assertEquals(ascending, ascending.reversed().map(::clock).sorted().map(Hlc::encode))
        assertEquals(ascending, ascending.reversed().sorted())
        clocks.texts("invalid").forEach { assertNull(Hlc.decode(it), it) }
    }

    @Test
    fun theNextClockIsTheOneToldThere() = cases.part("clocks").each("steps") { case ->
        val expected = case.textOrNull("issued")?.let { HlcResult.Issued(clock(it)) } ?: HlcResult.Exhausted
        assertEquals(expected, HlcStep.next(case.long("now"), case.texts("seen").map(::clock), case.text("device")), "$case")
    }

    // --- merges

    @Test
    fun theBatchesMakeTheStateToldThereInAnyOrderAndHoweverOften() = cases.each("merges") { case ->
        val name = case.text("name")
        val batches = case.getValue("batches").jsonArray.map { it.jsonObject.fields() to it.jsonObject.entries() }
        batches.orders().forEach { order ->
            for (received in listOf(order, order + order, order.flatMap { listOf(it, it) })) {
                val state = received.fold(OverlayState()) { state, (fields, entries) -> state.mergedWith(fields, entries) }
                assertEquals(case.fields().toSet(), state.fields, name)
                assertEquals(case.entries().toSet(), state.entries, name)
                case.part("present").forEach { (recordId, elements) ->
                    assertEquals(elements.jsonArray.map { it.jsonPrimitive.content }.toSet(), state.elementsOf(recordId), "$name: $recordId")
                }
            }
        }
        // All at once, as from a snapshot.
        val whole = OverlayState().mergedWith(batches.flatMap { it.first }, batches.flatMap { it.second })
        assertEquals(case.fields().toSet() to case.entries().toSet(), whole.fields to whole.entries, name)
    }

    // --- what opens a source

    @Test
    fun theAccessOfASourceIsWrittenAndReadAsToldThere() {
        val accesses = cases.part("accesses")
        accesses.each("texts") { case ->
            val secrets = case.part("secrets").mapValues { it.value.jsonPrimitive.content }
            val access = SourceAccess(SourceType.valueOf(case.text("type")), case.textOrNull("host"), case.text("scheme"), case.text("basePath"), secrets)
            assertEquals(case.text("text"), access.encode())
            assertEquals(access, SourceAccess.decode(case.text("text")))
        }
        accesses.texts("invalid").forEach { assertNull(SourceAccess.decode(it), it) }
    }

    // --- series and reminders

    @Test
    fun whatIsKeptOfASeriesIsWrittenAndReadAsToldThere() {
        val episodes = cases.part("episodes")
        episodes.each("last") { case ->
            val last = LastEpisode(case.long("watchedAt"), case.text("episode"))
            assertEquals(case.text("text"), last.encode())
            assertEquals(last, LastEpisode.decode(case.text("text")))
        }
        episodes.texts("invalidLast").forEach { assertNull(LastEpisode.decode(it), it) }
        episodes.each("seen") { case ->
            assertEquals(case.text("field"), EpisodesSeenContent.fieldOf(case.text("episode")))
            assertEquals(case.text("episode"), EpisodesSeenContent.episodeOf(case.text("field")))
        }
        episodes.texts("invalidSeen").forEach { assertNull(EpisodesSeenContent.episodeOf(it), it) }
    }

    @Test
    fun theNamesOfWhatWasWatchedAreWrittenAndReadAsToldThere() {
        val names = cases.part("names")
        names.each("delivered") { case -> assertEquals(case.text("text"), keptName(case.text("given"))) }
        fun JsonObject.name(of: (Int?, Int?, String?) -> EpisodeName) = of(getValue("season").jsonPrimitive.intOrNull, getValue("number").jsonPrimitive.intOrNull, textOrNull("title"))
        names.each("episodes") { case ->
            val name = case.name(::EpisodeName)
            assertEquals(case.text("text"), name.encode())
            assertEquals(name, EpisodeName.decode(case.text("text")))
        }
        names.each("episodesGiven") { case -> assertEquals(case.text("text"), case.name(EpisodeName::given).encode()) }
        names.texts("invalidEpisodes").forEach { assertNull(EpisodeName.decode(it), it) }
    }

    @Test
    fun aMovieSeenIsWrittenAndReadAsToldThere() {
        val movies = cases.part("movies")
        movies.each("seen") { case ->
            assertEquals(case.text("field"), MoviesSeenContent.fieldOf(case.text("movie")))
            assertEquals(case.text("movie"), MoviesSeenContent.movieOf(case.text("field")))
        }
        movies.texts("invalidSeen").forEach { assertNull(MoviesSeenContent.movieOf(it), it) }
    }

    @Test
    fun aReminderIsToldFromTheOthersAsSaidThere() {
        val identities = mutableListOf<String>()
        cases.each("reminders") { case ->
            val identity = ReminderContent.identityOf(case.text("source"), case.text("channel"), case.long("start"), case.textOrNull("title"))
            assertEquals(case.text("identity"), identity)
            identities += identity
        }
        assertEquals(identities.distinct(), identities)
    }

    // --- settings

    @Test
    fun aSettingGoesFromOneDeviceToAnotherAsSaidThere() {
        val differing = mutableListOf<String>()
        cases.part("settings").each("fields") { case ->
            val isShared = SettingRegistry.ALL.isPublishable(case.text("record"), case.text("field"))
            if (isShared != case.getValue("shared").jsonPrimitive.boolean) differing += "${case.text("record")} ${case.text("field")}"
        }
        assertEquals(emptyList(), differing)
    }

    @Test
    fun whatADeviceAnswersIsWrittenAndReadAsToldThere() {
        val settings = cases.part("settings")
        settings.each("answers") { case ->
            val answer = DeviceAnswer(clock(case.text("clock")), case.getValue("applied").jsonPrimitive.boolean)
            assertEquals(case.text("text"), answer.encode())
            assertEquals(answer, DeviceAnswer.decode(case.text("text")))
        }
        settings.texts("invalidAnswers").forEach { assertNull(DeviceAnswer.decode(it), it) }
    }

    @Test
    fun theFieldsThatHoldASecretAreThoseToldThere() {
        val settings = cases.part("settings")
        settings.texts("secret").forEach { assertTrue(isSecretField(it), it) }
        settings.texts("notSecret").forEach { assertFalse(isSecretField(it), it) }
    }

    // --- identifiers and positions

    @Test
    fun theIdentifiersAreThoseToldThere() {
        val identifiers = cases.part("identifiers")
        identifiers.each("items") { case ->
            val parts = case.getValue("parts").jsonArray.map { it.jsonPrimitive.contentOrNull }
            val item = when (val type = case.text("type")) {
                "channel" -> Channel(parts[0]!!, parts[1]!!)
                "group" -> ProviderGroup(parts[0]!!, parts[1]!!)
                "movie_category" -> TitleCategory(TitleKind.MOVIES, parts[0]!!, parts[1]!!)
                "series_category" -> TitleCategory(TitleKind.SERIES, parts[0]!!, parts[1]!!)
                "country" -> Country(parts[0])
                "theme" -> Theme(parts[0])
                "country_theme" -> CountryTheme(parts[0], parts[1])
                "source_country" -> InSource(parts[0]!!, Country(parts[1]))
                "source_theme" -> InSource(parts[0]!!, Theme(parts[1]))
                "source_country_theme" -> InSource(parts[0]!!, CountryTheme(parts[1], parts[2]))
                "shown_country" -> InSource(parts[0]!!, Country(parts[1]), isShown = true)
                "shown_theme" -> InSource(parts[0]!!, Theme(parts[1]), isShown = true)
                "shown_country_theme" -> InSource(parts[0]!!, CountryTheme(parts[1], parts[2]), isShown = true)
                else -> error("Unknown type $type")
            }
            assertEquals(case.text("text"), item.encode())
            assertEquals(item, ListItem.decode(case.text("text")))
        }
        identifiers.each("records") { case ->
            val record = assertNotNull(OverlayRecord.decode(case.text("text")), "$case")
            assertEquals(case.text("text"), record.encode())
            assertEquals(case.textOrNull("profile"), record.profileId, "$case")
        }
        identifiers.texts("invalidItems").forEach { assertNull(ListItem.decode(it), it) }
        identifiers.texts("invalidRecords").forEach { assertNull(OverlayRecord.decode(it), it) }
    }

    @Test
    fun theKeysOfThePositionsAreThoseToldThere() {
        val positions = cases.part("positions")
        positions.each("between") { case ->
            assertEquals(case.text("key"), FractionalIndex.between(case.textOrNull("before"), case.textOrNull("after")), "$case")
        }
        positions.texts("invalid").forEach { assertFalse(FractionalIndex.isValid(it), it) }
    }

    // --- the list

    @Test
    fun theListIsTheOneToldThere() {
        val case = cases.part("list")
        val state = OverlayState().mergedWith(case.fields(), case.entries())
        val overlay = state.listOverlay(case.text("profile"))
        val sources = case.getValue("sources").jsonArray.map { it.jsonObject }.map { source ->
            DeliveredSource(
                source.text("id"),
                source.long("createdAt"),
                source.texts("groups").withIndex().associate { (rank, key) -> key to rank.toLong() },
                source.getValue("channels").jsonArray.mapIndexed { order, it ->
                    val channel = it.jsonObject
                    DeliveredChannel(
                        channel.text("key"), channel.textOrNull("group"), order.toLong(), channel.textOrNull("country"), channel.textOrNull("theme"),
                        channel.textOrNull("guide"), channel.textOrNull("line"), channel.long("rank").toInt(),
                    )
                },
            )
        }

        val list = ListArrangement(sources, overlay).arrange(overlay)

        val shown = list.groups.filter { it.channels.isNotEmpty() || it.container is PersonalGroup }
        fun of(grouping: ListGrouping?) = shown.filter { it.grouping == grouping }
            .map { group -> group.container.encode() to group.channels.map { it.channel.encode() } }
        assertEquals(case.getValue("user").groups(), of(null))
        assertEquals(ListGrouping.entries.map { it.name.lowercase() }.toSet(), case.part("groupings").keys)
        case.part("groupings").forEach { (grouping, groups) -> assertEquals(groups.groups(), of(ListGrouping.valueOf(grouping.uppercase())), grouping) }
        assertEquals(
            case.part("qualities").mapValues { (_, line) -> line.jsonArray.map { it.jsonPrimitive.content } },
            list.channels.filter { it.qualities.isNotEmpty() }.associate { line -> line.channel.encode() to line.qualities.map { it.encode() } },
        )
    }

    /** The list of each source alone, whatever the order in which what makes it comes. */
    @Test
    fun theListOfOneSourceIsTheOneToldThere() = cases.part("lists").each("cases") { case ->
        val household = case.texts("sources")
        val batches = case.getValue("batches").jsonArray.map { it.jsonObject.shortFields("fields") to it.jsonObject.shortEntries() }
        states(batches).forEach { state ->
            case.part("expected").forEach { (sourceId, expected) ->
                val name = "${case.text("name")}, in $sourceId"
                val parts = state.partsOf("P", case.getValue("child").jsonPrimitive.boolean, sourceId, isAlone = household.size == 1)
                val overlay = state.listOverlay("P", parts = parts)
                val list = ListArrangement(listOf(twoCountries(sourceId, household.indexOf(sourceId))), overlay).arrange(overlay)
                val countries = list.groups.filter { it.grouping == ListGrouping.COUNTRY && it.channels.isNotEmpty() }.map { (it.container as Country).code }
                assertEquals(expected.jsonObject.texts("country"), countries, name)
                (expected.jsonObject["ranking"])?.let { assertEquals(it.jsonPrimitive.content, state.layoutOf("P", parts).ranking?.code, name) }
                expected.jsonObject["user"]?.let { groups ->
                    val names = overlay.personalGroups.associate { it.group to it.state.name }
                    assertEquals(groups.groups(), list.groups.filter { it.container is PersonalGroup }.map { group -> names.getValue(group.container as PersonalGroup) to group.channels.map { it.channel.encode() } }, name)
                }
            }
        }
    }

    private fun twoCountries(id: String, rank: Int) = DeliveredSource(
        id, 1_000L * (rank + 1), emptyMap(), listOf(DeliveredChannel("fr", null, 0, "FR", "news"), DeliveredChannel("be", null, 1, "BE", "sport")),
    )

    @Test
    fun aChildIsShownASourceAsToldThereInAnyOrder() = cases.part("child_sources").each("cases") { case ->
        val batches = case.getValue("batches").jsonArray.map { batch ->
            val (writes, deletions) = batch.jsonArray.map { it.jsonArray }.partition { it.size == 4 }
            JsonObject(mapOf("fields" to JsonArray(writes))).shortFields("fields") to
                deletions.map { (set, id) -> OverlaySetEntry(set.jsonPrimitive.content, id.jsonPrimitive.content, Hlc(0, 0, ""), null) }
        }
        states(batches).forEach { state ->
            val access = state.childSources().accessOf("P", case.text("source"), before = null, isListPerSource = true)
            assertEquals(case.getValue("shown").jsonPrimitive.boolean, access == ChildAccess.SHOWN, "${case.text("name")}: $access")
        }
    }

    /** What [batches] make in every order, each by itself, then in every way to put those that follow one another together. */
    private fun states(batches: List<Pair<List<OverlayField>, List<OverlaySetEntry>>>): List<OverlayState> = batches.orders().flatMap { order ->
        (0 until (1 shl (order.size - 1))).map { cuts ->
            var state = OverlayState()
            var fields = emptyList<OverlayField>()
            var entries = emptyList<OverlaySetEntry>()
            order.forEachIndexed { index, (nextFields, nextEntries) ->
                fields = fields + nextFields
                entries = entries + nextEntries
                if (index == order.lastIndex || (cuts shr index) and 1 == 1) {
                    state = state.mergedWith(fields, entries)
                    fields = emptyList()
                    entries = emptyList()
                }
            }
            state
        }
    }.distinct()

    // --- reading

    private fun JsonObject.shortFields(name: String): List<OverlayField> = getValue(name).jsonArray.map { it.jsonArray }.map { (record, field, value, clock) ->
        OverlayField(record.jsonPrimitive.content, field.jsonPrimitive.content, value.jsonPrimitive.value(), clock(clock.jsonPrimitive.content))
    }

    private fun JsonObject.shortEntries(): List<OverlaySetEntry> = getValue("entries").jsonArray.map { it.jsonArray }.map { (set, element, tag, removedAt) ->
        OverlaySetEntry(set.jsonPrimitive.content, element.jsonPrimitive.content, clock(tag.jsonPrimitive.content), removedAt.jsonPrimitive.longOrNull)
    }

    private fun JsonObject.part(name: String): JsonObject = getValue(name).jsonObject

    private fun JsonObject.each(name: String, check: (JsonObject) -> Unit) {
        val all = getValue(name).jsonArray
        assertTrue(all.isNotEmpty(), name)
        all.forEach { check(it.jsonObject) }
    }

    private fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.also { check(it.isString) { "$name is no text" } }.content

    private fun JsonObject.textOrNull(name: String): String? = getValue(name).jsonPrimitive.contentOrNull

    private fun JsonObject.long(name: String): Long = getValue(name).jsonPrimitive.long

    private fun JsonObject.texts(name: String): List<String> = getValue(name).jsonArray.map { it.jsonPrimitive.content }

    private fun JsonElement.groups(): List<Pair<String, List<String>>> =
        jsonArray.map { group -> group.jsonArray.let { (key, channels) -> key.jsonPrimitive.content to (channels as JsonArray).map { it.jsonPrimitive.content } } }

    private fun clock(text: String): Hlc = assertNotNull(Hlc.decode(text), text)

    private fun JsonObject.fields(): List<OverlayField> = getValue("fields").jsonArray.map { it.jsonObject }.map {
        OverlayField(it.text("record"), it.text("field"), it.getValue("value").jsonPrimitive.value(), clock(it.text("clock")))
    }

    private fun JsonPrimitive.value(): OverlayValue = when {
        this is JsonNull -> OverlayValue.Cleared
        isString -> OverlayValue.Text(content)
        else -> OverlayValue.Integer(long)
    }

    private fun JsonObject.entries(): List<OverlaySetEntry> = getValue("entries").jsonArray.map { it.jsonObject }.map {
        OverlaySetEntry(it.text("record"), it.text("element"), clock(it.text("tag")), it.getValue("removedAt").jsonPrimitive.longOrNull)
    }

    private fun <T> List<T>.orders(): List<List<T>> =
        if (size < 2) listOf(this) else indices.flatMap { first -> (take(first) + drop(first + 1)).orders().map { listOf(this[first]) + it } }
}
