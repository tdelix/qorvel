package io.github.zimbrel.qorvel.core.device

import kotlin.test.Test
import kotlin.test.assertEquals

class HardwareDiagnosticTest {

    private val profile = HardwareProfile(
        totalMemoryBytes = 2_013_265_920L,
        isLowRamDevice = false,
        cpuCores = 4,
        cpuMaxFrequencyKhz = 1_800_000,
        sdkInt = 28,
        hardwareDecoders = HardwareDecoding.entries.toSet(),
        displayHdr = true,
    )

    @Test
    fun theLineCarriesTheElevenFieldsAndNothingElse() {
        assertEquals(
            "memoryBytes=2013265920 lowRam=false cores=4 cpuMaxKhz=1800000 api=28 " +
                "decoders=AV1,HDR,HEVC,UHD displayHdr=true level=standard slowFrames=0.034 heapBytes=201326592 streamBytes=117440512",
            HardwareDiagnostic.line(profile, RenderLevel.STANDARD, 0.0341, HEAP_BYTES, STREAM_BYTES),
        )
    }

    @Test
    fun unknownValuesAreWrittenAsSuch() {
        assertEquals(
            "memoryBytes=2013265920 lowRam=true cores=2 cpuMaxKhz=unknown api=24 " +
                "decoders=none displayHdr=false level=light slowFrames=none heapBytes=201326592 streamBytes=117440512",
            HardwareDiagnostic.line(
                profile.copy(isLowRamDevice = true, cpuCores = 2, cpuMaxFrequencyKhz = null, sdkInt = 24, hardwareDecoders = emptySet(), displayHdr = false),
                RenderLevel.LIGHT,
                null, HEAP_BYTES, STREAM_BYTES,
            ),
        )
    }

    @Test
    fun theShareIsRoundedToThreeDecimals() {
        fun share(value: Double) = HardwareDiagnostic.line(profile, RenderLevel.RICH, value, HEAP_BYTES, STREAM_BYTES).substringAfter("slowFrames=").substringBefore(' ')
        assertEquals("0.033", share(1.0 / 30))
        assertEquals("0.000", share(0.0))
        assertEquals("1.000", share(1.0))
        assertEquals("0.667", share(2.0 / 3))
        assertEquals("0.005", share(0.0049))
    }

    private companion object {
        const val HEAP_BYTES = 201_326_592L
        const val STREAM_BYTES = 117_440_512L
    }
}
