package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.model.SourceType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the devices share beside the lists: its names, its fields and what nothing prints. Fictive values only. */
class SharedRecordsTest {
    private val channel = Channel("S", "t:a/b")

    @Test
    fun everyRecordHasItsNameItsScopeAndItsSource() {
        val records = listOf(
            Named(SharedRecord.Source("S"), "source/S", profile = null, source = "S"),
            Named(SharedRecord.Guide("G"), "epg_source/G", profile = null, source = null),
            Named(SharedRecord.SourceIndex("S"), "source_index/S", profile = null, source = "S"),
            Named(SharedRecord.SourceFile("S"), "source_file/S", profile = null, source = "S"),
            Named(SharedRecord.Profile("P"), "profile/P", profile = null, source = null),
            Named(SharedRecord.SourceTwins("S"), "source_twins/S", profile = null, source = "S"),
            Named(SharedRecord.ProfileTwins("P"), "profile_twins/P", profile = "P", source = null),
            Named(SharedRecord.History("P", channel), "history/P/S/t:a%2Fb", profile = "P", source = "S"),
            Named(SharedRecord.HistoryErasure("P"), "history_erasure/P", profile = "P", source = null),
            Named(SharedRecord.Resume("P", ResumeTarget.Movie("S", "7")), "resume/P/movie/S/7", profile = "P", source = "S"),
            Named(SharedRecord.Resume("P", ResumeTarget.Replay(channel, 12)), "resume/P/replay/S/t:a%2Fb/12", profile = "P", source = "S"),
            Named(SharedRecord.Resume("P", ResumeTarget.Episode("S", "a/b", "7")), "resume/P/episode/S/a%2Fb/7", profile = "P", source = "S"),
            Named(SharedRecord.SeriesWatched("P", "S", "a/b"), "series_watched/P/S/a%2Fb", profile = "P", source = "S"),
            Named(SharedRecord.EpisodesSeen("P", "S", "a/b"), "episodes_seen/P/S/a%2Fb", profile = "P", source = "S"),
            Named(SharedRecord.MoviesSeen("P", "S"), "movies_seen/P/S", profile = "P", source = "S"),
            Named(SharedRecord.Resume("P", ResumeTarget.Recording("R")), "resume/P/recording/R", profile = "P", source = null),
            Named(SharedRecord.Reminder("P", "S", "0f".repeat(32)), "reminder/P/S/${"0f".repeat(32)}", profile = "P", source = "S"),
            Named(SharedRecord.Setting(null, "K"), "setting/K", profile = null, source = null),
            Named(SharedRecord.Setting("P", "K"), "setting/P/K", profile = "P", source = null),
            Named(SharedRecord.Device("D"), "device/D", profile = null, source = null),
            Named(SharedRecord.Variant("V"), "variant/V", profile = null, source = null),
            Named(SharedRecord.Playlist("P", "L"), "playlist/P/L", profile = "P", source = null),
        )

        records.forEach { (record, text, profile, source) ->
            assertEquals(text, record.encode())
            assertEquals(record, OverlayRecord.decode(text))
            assertEquals(profile, record.profileId, text)
            assertEquals(listOfNotNull(source), sourcesOf(text, "name"), text)
        }
        assertEquals(records.size, records.map { it.text }.toSet().size)
    }

    private data class Named(val record: SharedRecord, val text: String, val profile: String?, val source: String?)

    @Test
    fun aMemberOfAVariantOrOfAPlaylistIsOfItsSource() = listOf(SharedRecord.Variant("V"), SharedRecord.Playlist("P", "L")).forEach { record ->
        assertEquals(listOf("S"), sourcesOf(record.encode(), channel.encode()))
    }

    @Test
    fun aFieldOfADeviceHasItsNameAndGoesWithWhatItIsAbout() {
        val setting = DeviceField.Setting("idle_stop_hours")
        val engine = DeviceField.Setting("engine." + channel.encode())
        val own = DeviceField.Own(OverlayRecord.Layout("a/b").encode(), "ranking")
        val all = listOf(
            NamedField(setting, "set/idle_stop_hours"),
            NamedField(engine, "set/engine.channel/S/t:a%2Fb", sources = listOf("S")),
            NamedField(own, "own/layout/a%2Fb/ranking", profiles = listOf("a/b")),
            NamedField(DeviceField.About("a/b"), "about/a%2Fb"),
            NamedField(DeviceField.Answer(engine), "ack/set/engine.channel/S/t:a%2Fb", sources = listOf("S")),
            NamedField(DeviceField.Answer(own), "ack/own/layout/a%2Fb/ranking", profiles = listOf("a/b")),
        )
        all.forEach { (field, text, sources, profiles) ->
            assertEquals(text, field.encode())
            assertEquals(field, DeviceField.decode(text))
            assertEquals(sources, sourcesOf("device/D", text), text)
            assertEquals(profiles, profilesOf("device/D", text), text)
            // In the record of something else, it is a name like another.
            assertEquals(emptyList(), sourcesOf("later/D", text) + profilesOf("later/D", text), text)
        }
        listOf("", "set", "set/", "own/ranking", "about/a/b", "ack/about/x", "ack/ack/set/x", "ack/later", "later/x", "own/layout/P/50%").forEach { assertNull(DeviceField.decode(it), it) }
    }

    private data class NamedField(val field: DeviceField, val text: String, val sources: List<String> = emptyList(), val profiles: List<String> = emptyList())

    // --- fields

    @Test
    fun whatIsWrittenReadsBack() {
        SourceType.entries.map(::source).forEach { assertEquals(it, SourceContent.of(it.fields().written())) }
        val file = SourceAccess(SourceType.M3U, null, "http", "", mapOf(LIST_URL to "file:$SECRET"))
        listOf(file, null).map { source(SourceType.M3U).copy(access = it, streamFormat = null, maxConnections = 2) }
            .forEach { assertEquals(it, SourceContent.of(it.fields().written())) }
        listOf(GuideContent(SECRET, -60, 9, 3, "S"), GuideContent(null, 0, 9, 3)).forEach { assertEquals(it, GuideContent.of(it.fields().written())) }
        val child = ProfileContent("Zoé", true, PinDigest("aa$SECRET", "bb"), 12, "fr", "fr,nl", "", "#102030", "night", 3)
        val plain = ProfileContent("@default", false, null, null, null, null, null, null, null, 3)
        listOf(child, plain).forEach { assertEquals(it, ProfileContent.of(it.fields().written())) }
        WatchedChannel(5, 60_000).let { assertEquals(it, WatchedChannel.of(it.fields().written())) }
        listOf(ResumePoint(9, 100, "Salon", 5), ResumePoint(9, null, "", 5)).forEach { assertEquals(it, ResumePoint.of(it.fields().written())) }
        assertEquals(ATTACHMENT, Attachment.of(ATTACHMENT.fields().written()))
        SourceIndexContent(ATTACHMENT, "ab", 5, "device-a").let { assertEquals(it, SourceIndexContent.of(it.fields().written())) }
        LastEpisode(5, "a/b").let { assertEquals(it, LastEpisode.of(it.fields().written())) }
        listOf("News", null).map { ReminderContent("t:a/b", 5, 9, it, isInGuide = it != null, createdAt = 3) }
            .forEach { assertEquals(it, ReminderContent.of(it.fields().written())) }
        assertEquals(OverlayValue.Integer(3), settingValueOf(settingField(OverlayValue.Integer(3)).written()))
        assertNull(settingValueOf(settingField(OverlayValue.Cleared).written()))
    }

    @Test
    fun theListsTheUserMakesKeepTheOrderOfTheirChannels() {
        val order = mapOf(channel.encode() to OverlayValue.Text("V"))

        val variant = VariantContent.of((VariantContent.mainField(channel) + order).written(), setOf(channel))
        assertEquals(VariantContent(channel, mapOf(channel to OrderPosition("V", "a"))), variant)
        assertNull(VariantContent.of(VariantContent.mainField(null).written(), setOf(channel)).main)
        assertNull(VariantContent.of(VariantContent.mainField(channel).written(), emptySet()).main)

        val fields = PlaylistContent.nameField("Mine") + PlaylistContent.firstNumberField(100) + (POSITION to OverlayValue.Text("V")) + order
        val playlist = PlaylistContent("Mine", 100, OrderPosition("V", "a"), mapOf(channel to OrderPosition("V", "a")))
        assertEquals(playlist, PlaylistContent.of(fields.written()))
        assertEquals(1, PlaylistContent.of(PlaylistContent.nameField("Mine").written())?.firstNumber)
        assertFailsWith<IllegalArgumentException> { PlaylistContent.nameField(" ") }
        for ((written, read) in listOf(1 to 1, 999_999 to 999_999, 0 to 1, -4 to 1, 1_000_000 to 1)) {
            assertEquals(read, PlaylistContent.of((PlaylistContent.nameField("Mine") + PlaylistContent.firstNumberField(written)).written())?.firstNumber)
        }
    }

    @Test
    fun aRecordWithoutWhatMakesItIsNone() {
        assertNull(PlaylistContent.of(PlaylistContent.nameField(null).written()))
        assertNull(SourceContent.of(source(SourceType.M3U).fields().written() - "refresh_interval_ms"))
        assertNull(GuideContent.of(GuideContent(SECRET, 0, 9, 3).fields().plus(GUIDE_URL to OverlayValue.Cleared).written()))
        assertNull(ResumePoint.of(ResumePoint(9, 100, "Salon", 5).fields().plus("position_ms" to OverlayValue.Cleared).written()))
        assertNull(Attachment.of(ATTACHMENT.fields().written() - ATTACHMENT_KEY))
        assertNull(LastEpisode.of(mapOf(LAST_EPISODE to OverlayValue.Cleared).written()))
        assertNull(ReminderContent.of(ReminderContent("one", 5, 9, "News", true, 3).fields().plus(START to OverlayValue.Cleared).written()))
    }

    /** Whatever a provider calls an episode, its field is no other one, least of all a secret. */
    @Test
    fun theEpisodesSeenAreReadApartFromAllOtherFields() {
        val fields = SECRET_FIELDS.associate { EpisodesSeenContent.fieldOf(it) to OverlayValue.Integer(5) }
        assertEquals(emptySet(), fields.keys intersect SECRET_FIELDS)
        val others = mapOf(EpisodesSeenContent.fieldOf("cleared") to OverlayValue.Cleared, EpisodesSeenContent.fieldOf("text") to OverlayValue.Text("5"), "later" to OverlayValue.Integer(5))
        assertEquals(SECRET_FIELDS.associateWith { 5L }, EpisodesSeenContent.of((fields + others).written()))
        assertFalse("News" in "${ReminderContent("one", 5, 9, "News", true, 3)}")
    }

    // --- what opens a source

    /** Nor is it ever made up of what remains and of another value. */
    @Test
    fun aSourceWhoseAccessLacksAPartHasNone() {
        SourceType.entries.forEach { type ->
            val whole = accessOf(type)
            val text = whole.encode()
            assertEquals(whole, SourceAccess.decode(text))
            whole.secrets.keys.forEach { missing ->
                assertNull(SourceAccess.of(type, whole.host, whole.scheme, whole.basePath, whole.secrets - missing))
                assertFailsWith<IllegalArgumentException> { whole.copy(secrets = whole.secrets - missing) }
            }
            listOf(text.substringBeforeLast('/'), "$text/", "LATER" + text.substring(text.indexOf('/')), "").forEach {
                assertNull(SourceContent.of(source(type).fields().plus(SOURCE_ACCESS to OverlayValue.Text(it)).written())!!.access, type.name)
            }
            assertNull(SourceContent.of(source(type).fields().plus(SOURCE_ACCESS to OverlayValue.Cleared).written())!!.access)
        }
        assertNull(SourceAccess.of(SourceType.XTREAM, null, "http", "", mapOf(USERNAME to "u", PASSWORD to "p")))
        assertFailsWith<IllegalArgumentException> { accessOf(SourceType.M3U).copy(secrets = mapOf("name" to "x")) }
    }

    // --- secrets

    @Test
    fun theSecretsAreMarkedAndNothingPrintsThem() {
        val contents = SourceType.entries.map { source(it) to source(it).fields() } + listOf(
            GuideContent(SECRET, 0, 9, 3).let { it to it.fields() },
            ProfileContent("Zoé", true, PinDigest(SECRET, SECRET), 12, null, null, null, null, null, 3).let { it to it.fields() },
            ATTACHMENT.let { it to it.fields() },
            SourceIndexContent(ATTACHMENT, "ab", 5, "device-a").let { it to it.fields() },
        )
        contents.forEach { (content, fields) ->
            val holding = fields.filterValues { it is OverlayValue.Text && SECRET in it.value }.keys
            assertTrue(holding.isNotEmpty(), "$content")
            assertTrue(SECRET_FIELDS.containsAll(holding), "$holding")
            assertFalse(SECRET in "$content ${fields.written()}", "$content")
        }
        assertEquals(SECRET_FIELDS - SOURCE_SECRETS, contents.flatMapTo(mutableSetOf(LOGO, "delivered_logo")) { (_, fields) -> fields.keys.filter { it in SECRET_FIELDS } })
        // The path and the port of a provider are no secret, but no log needs them.
        assertFalse("8080" in "${source(SourceType.XTREAM)}")
    }

    // --- history

    @Test
    fun whatWasWatchedBeforeAnErasureIsForgottenWhateverComesFirst() {
        val other = Channel("S", "other")
        val before = history("P", channel, at(5, "b")) + history("P", other, at(5, "b")) + history("Q", channel, at(5, "b"))
        val erasure = WatchedChannel.erasure().map { (field, value) -> OverlayField(SharedRecord.HistoryErasure("P").encode(), field, value, at(6, "a")) }
        val after = history("P", other, at(7, "b"))

        listOf(listOf(before, erasure, after), listOf(after, erasure, before), listOf(erasure, before, after)).forEach { batches ->
            val state = batches.fold(OverlayState()) { state, fields -> state.mergedWith(fields, emptyList()) }
            assertEquals(mapOf(other to WatchedChannel(7, 1)), state.watchedBy("P"))
            assertEquals(mapOf(channel to WatchedChannel(5, 1)), state.watchedBy("Q"))
        }
        assertEquals(setOf(channel, other), OverlayState().mergedWith(before, emptyList()).watchedBy("P").keys)
    }

    private fun history(profile: String, channel: Channel, hlc: Hlc) = WatchedChannel(hlc.physicalMillis, 1).fields()
        .map { (field, value) -> OverlayField(SharedRecord.History(profile, channel).encode(), field, value, hlc) }

    // --- guides

    @Test
    fun aGuideServesTheSourcesItIsLinkedToAsLongAsBothAreThere() {
        fun link(source: String, guide: String, time: Long, removedAt: Long? = null) =
            OverlaySetEntry(SharedRecord.Source(source).encode(), SharedRecord.Source.elementOf(guide), at(time, "a"), removedAt)
        fun guide(id: String, url: OverlayValue) = GuideContent(null, 0, 9, 3).fields().plus(GUIDE_URL to url)
            .map { (field, value) -> OverlayField(SharedRecord.Guide(id).encode(), field, value, at(1, "a")) }
        val state = OverlayState().mergedWith(
            guide("G/1", OverlayValue.Text("https://example.invalid/g")) + guide("gone", OverlayValue.Cleared),
            // Taken away on one device while another adds it again: the second addition stands.
            listOf(link("S", "G/1", 1, removedAt = 5), link("S", "G/1", 2), link("S", "gone", 1), link("S", "unknown", 1), link("T", "G/1", 1, removedAt = 5)),
        )

        assertEquals(setOf("G/1"), state.guidesOf("S"))
        assertEquals(emptySet(), state.guidesOf("T"))
        val mark = OverlaySetEntry("deleted_sources", "S", at(0, ""), removedAtMillis = null)
        assertEquals(emptySet(), state.mergedWith(emptyList(), listOf(mark)).guidesOf("S"))
    }

    // --- clocks of what was written without one

    @Test
    fun aFormerWriteTakesTheTimeOfItsChange() {
        val firstTold = Hlc(1_000, 7, "a")

        assertEquals(Hlc(400, 0, "a"), HlcStep.ofFormerWrite(400, firstTold))
        assertEquals(Hlc(0, 0, "a"), HlcStep.ofFormerWrite(0, firstTold), "a box that booted in 1970")
        listOf(null, -1L, 1_000L, 5_000L, Long.MAX_VALUE).forEach { assertEquals(firstTold, HlcStep.ofFormerWrite(it, firstTold), "$it") }
    }

    private fun at(time: Long, device: String) = Hlc(time, 0, device)

    private fun Map<String, OverlayValue>.written() = mapValues { (field, value) -> OverlayField("record", field, value, at(1, "a")) }

    private fun source(type: SourceType) = SourceContent("Fictional provider", accessOf(type), "HLS", 60, 21_600_000, null, 3)

    private fun accessOf(type: SourceType) = SourceAccess(type, "example.invalid:8080", "https", "/panel", SECRETS_BY_TYPE.getValue(type))

    private companion object {
        const val SECRET = "fictive-secret"
        val ATTACHMENT = Attachment("id-1", SECRET, "ab", 4_096, 9_000)
        val SECRETS_BY_TYPE = mapOf(
            SourceType.M3U to mapOf(LIST_URL to "https://example.invalid/$SECRET.m3u"),
            SourceType.XTREAM to mapOf(USERNAME to SECRET, PASSWORD to SECRET),
            SourceType.STALKER to mapOf(MAC to SECRET, SERIAL_NUMBER to SECRET),
        )
    }
}
