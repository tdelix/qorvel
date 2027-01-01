package io.github.zimbrel.qorvel.core.sources.m3u

import io.github.zimbrel.qorvel.core.catchup.ReplayAddress
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.CatchupMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

// Fictive addresses only. 20:30 to 22:00 in Brussels, asked two hours after it started.
class M3uReplayTest {

    private val slot = ReplaySlot(Instant.fromEpochSeconds(START), Instant.fromEpochSeconds(END))

    @Test
    fun theDefaultModePlaysTheSourceAlone() {
        assertEquals("$HOST/archive/$START/5400.ts", replay(CatchupMode.DEFAULT, "$HOST/archive/{utc}/{duration}.ts"))
    }

    @Test
    fun theAppendModeAddsTheSourceToTheLiveAddress() {
        assertEquals("$LIVE?token=fictive&cutv=$START", replay(CatchupMode.APPEND, "&cutv={utc}", live = "$LIVE?token=fictive"))
    }

    @Test
    fun theShiftModeAddsTheStartAndTheCurrentTime() {
        assertEquals("$LIVE?utc=$START&lutc=$NOW", replay(CatchupMode.SHIFT))
        assertEquals("$LIVE?token=fictive&utc=$START&lutc=$NOW", replay(CatchupMode.SHIFT, live = "$LIVE?token=fictive"))
    }

    @Test
    fun theFlussonicModeNamesTheStartAndTheLengthInThePlaylist() {
        mapOf(
            "$HOST/one/index.m3u8" to "$HOST/one/index-$START-5400.m3u8",
            "$HOST/one/mono.m3u8?token=fic/tive" to "$HOST/one/mono-$START-5400.m3u8?token=fic/tive",
            "HTTP://stream.example.invalid/one/video.m3u8" to "HTTP://stream.example.invalid/one/video-$START-5400.m3u8",
            "$HOST/group/one/mpegts?token=fictive" to "$HOST/group/one/index-$START-5400.m3u8?token=fictive",
        ).forEach { (live, expected) -> assertEquals(expected, replay(CatchupMode.FLUSSONIC, live = live), live) }
    }

    @Test
    fun timesAreWrittenInSecondsUnderEveryName() {
        mapOf(
            "{utc}" to START, "\${start}" to START, "{utcend}" to END, "\${end}" to END, "{lutc}" to NOW, "\${now}" to NOW,
            "\${timestamp}" to NOW, "{duration}" to 5400L, "\${duration}" to 5400L, "\${offset}" to 7200L,
        ).forEach { (variable, expected) -> assertEquals("$LIVE$expected", replay(CatchupMode.APPEND, variable), variable) }
    }

    // Rounded down, the end or the beginning of the programme would be missing.
    @Test
    fun lengthsMayBeCountedInAUnitAndAreRoundedUp() {
        mapOf("{duration:60}" to 90L, "{duration:3600}" to 2L, "{offset:60}" to 120L, "{offset:7000}" to 2L, "{offset:1}" to 7200L)
            .forEach { (variable, expected) -> assertEquals("$LIVE$expected", replay(CatchupMode.APPEND, variable), variable) }
    }

    // Asked 30 s past a minute, and a programme that starts 40 s past one: the address starts the replay a little early.
    @Test
    fun theLengthReachesTheEndOfTheProgrammeFromTheStartTheAddressNames() {
        val later = NOW + 30
        mapOf(
            "{offset:60}/{duration:60}" to "121/91",
            "{offset:60}/{duration}" to "121/5430",
            "{offset:3600}/{duration:3600}" to "3/3",
            "{offset}/{duration:60}" to "7230/90",
        ).forEach { (template, expected) -> assertEquals("$LIVE$expected", replay(CatchupMode.APPEND, template, now = later), template) }

        val offMinute = ReplaySlot(Instant.fromEpochSeconds(START + 40), Instant.fromEpochSeconds(END + 10))
        mapOf(
            "{H}-{M}/{duration:60}" to "20-30/91",
            "{utc:H-M}/{duration}" to "20-30/5410",
            "{H}-{M}-{S}/{duration}" to "20-30-40/5370",
            "{utc:HMS}/{duration}" to "203040/5370",
            "{utc}/{duration:60}/{lutc:H-M}" to "${START + 40}/90/22-30",
        ).forEach { (template, expected) -> assertEquals("$LIVE$expected", replay(CatchupMode.APPEND, template, over = offMinute), template) }
    }

    // Asked 30 s past a minute, for a programme that starts 40 s past one.
    @Test
    fun theStartToldIsTheOneTheAddressNames() {
        val offMinute = ReplaySlot(Instant.fromEpochSeconds(START + 40), Instant.fromEpochSeconds(END))
        mapOf(
            "{utc}/{duration}" to 40L, "{Y}-{m}-{d}:{H}-{M}-{S}" to 40L, "{offset}" to 40L, "{duration}" to 40L,
            "{Y}-{m}-{d}:{H}-{M}" to 0L, "{utc:YmdHM}" to 0L, "{offset:60}" to 30L,
        ).forEach { (template, expected) ->
            assertEquals(START + expected, address(CatchupMode.APPEND, template, over = offMinute, now = NOW + 30)?.startsAt?.epochSeconds, template)
        }
        assertEquals(START + 40, address(CatchupMode.SHIFT, "{H}-{M}", over = offMinute)?.startsAt?.epochSeconds, "the template is not that of this mode")
    }

    @Test
    fun whereAReplayMayStartIsToldByItsTemplate() {
        mapOf(
            "{utc}" to ReplayStarts.ANYWHERE, "\${start}/{duration}" to ReplayStarts.ANYWHERE, "{offset}" to ReplayStarts.ANYWHERE,
            "{offset:60}" to ReplayStarts.ANYWHERE, "{utc:YmdHMS}" to ReplayStarts.ANYWHERE, "{Y}-{m}-{d}T{H}:{M}:{S}" to ReplayStarts.ANYWHERE,
            "{utc:YmdHM}" to ReplayStarts.ON_THE_MINUTE, "{Y}-{m}-{d}:{H}-{M}/{duration:60}" to ReplayStarts.ON_THE_MINUTE,
            "{duration}" to ReplayStarts.AT_THE_BEGINNING, "{utcend}" to ReplayStarts.AT_THE_BEGINNING, "{lutc:HMS}" to ReplayStarts.AT_THE_BEGINNING,
            "{utc:Ymd}" to ReplayStarts.AT_THE_BEGINNING, "{Y}{m}{d}{H}" to ReplayStarts.AT_THE_BEGINNING, "{offset:3600}" to ReplayStarts.AT_THE_BEGINNING,
        ).forEach { (template, expected) ->
            assertEquals(expected, m3uReplayStarts(Catchup(CatchupMode.APPEND, source = template)), template)
            assertEquals(expected, m3uReplayStarts(Catchup(CatchupMode.DEFAULT, source = "$HOST/$template")), template)
        }
        assertEquals(ReplayStarts.ANYWHERE, m3uReplayStarts(Catchup(CatchupMode.SHIFT)))
        assertEquals(ReplayStarts.ANYWHERE, m3uReplayStarts(Catchup(CatchupMode.FLUSSONIC)))
    }

    @Test
    fun datesAreWrittenInTheZoneOfTheDevice() {
        mapOf(
            "{Y}-{m}-{d}T{H}:{M}:{S}" to "2026-12-14T20:30:00",
            "{utc:YmdHM}" to "202612142030",
            "\${start:Y-m-d:H-M}" to "2026-12-14:20-30",
            "{utcend:H:M}" to "22:00", "\${end:HMS}" to "220000",
            "{lutc:H:M}" to "22:30", "\${now:H:M}" to "22:30", "\${timestamp:H:M}" to "22:30",
        ).forEach { (template, expected) -> assertEquals("$LIVE$expected", replay(CatchupMode.APPEND, template), template) }
    }

    @Test
    fun severalVariablesAreFilledAtOnce() {
        assertEquals("$LIVE?start=202612142030&end=202612142200", replay(CatchupMode.APPEND, "?start={utc:YmdHM}&end=\${end:YmdHM}"))
    }

    // A wrong address behind a "watch again" icon is worse than no icon.
    @Test
    fun whatCannotBeWrittenIsNoReplay() {
        listOf(
            Catchup(mode = null, source = "$HOST/{utc}") to LIVE,
            Catchup(CatchupMode.DEFAULT) to LIVE,
            Catchup(CatchupMode.APPEND) to LIVE,
            Catchup(CatchupMode.DEFAULT, source = "?utc={utc}") to LIVE,
            Catchup(CatchupMode.APPEND, source = "?id={catchup-id}") to LIVE,
            Catchup(CatchupMode.APPEND, source = "?d={duration:0}") to LIVE,
            Catchup(CatchupMode.APPEND, source = "?d={duration:x}") to LIVE,
            Catchup(CatchupMode.APPEND, source = "?y={Y:2}") to LIVE,
            Catchup(CatchupMode.FLUSSONIC) to "$HOST/one/live",
            Catchup(CatchupMode.FLUSSONIC) to "$HOST/index.m3u8",
            Catchup(CatchupMode.FLUSSONIC) to "$HOST/one/MPEGTS",
            Catchup(CatchupMode.FLUSSONIC) to "$HOST/one/index.M3U8",
            Catchup(CatchupMode.FLUSSONIC) to "udp://239.0.0.1/one/mpegts",
        ).forEach { (catchup, live) ->
            assertNull(m3uReplayUrl(live, catchup, slot, Instant.fromEpochSeconds(NOW), ZONE), "$catchup ${catchup.source} $live")
            assertFalse(canReplay(live, catchup), "$catchup ${catchup.source} $live")
        }
        assertTrue(canReplay(LIVE, Catchup(CatchupMode.APPEND, source = "?utc={utc}&end={utcend:H}")))
        assertTrue(canReplay(LIVE, Catchup(CatchupMode.SHIFT)))
    }

    @Test
    fun theLiveAddressIsNoTemplate() {
        assertEquals("$HOST/{utc}/1.ts?utc=$START", replay(CatchupMode.APPEND, "?utc={utc}", live = "$HOST/{utc}/1.ts"))
    }

    private fun replay(mode: CatchupMode, source: String? = null, live: String = LIVE, over: ReplaySlot = slot, now: Long = NOW): String? =
        address(mode, source, live, over, now)?.url

    private fun address(mode: CatchupMode, source: String?, live: String = LIVE, over: ReplaySlot = slot, now: Long = NOW): ReplayAddress? =
        m3uReplayUrl(live, Catchup(mode, source = source), over, Instant.fromEpochSeconds(now), ZONE)

    private companion object {
        const val HOST = "http://stream.example.invalid"
        const val LIVE = "$HOST/live/1.ts"
        const val ZONE = "Europe/Brussels"
        const val START = 1_797_276_600L
        const val END = START + 5400
        const val NOW = START + 7200
    }
}
