package io.github.zimbrel.qorvel.tv.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CpuFrequencyReaderTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val cpuDir: File get() = folder.root

    private fun core(name: String, maxFrequency: String) {
        File(cpuDir, "$name/cpufreq").apply { mkdirs() }.resolve("cpuinfo_max_freq").writeText(maxFrequency)
    }

    @Test
    fun theFastestCoreGivesTheMaximum() {
        core("cpu0", "1512000\n")
        core("cpu4", "2016000\n")

        assertEquals(2_016_000, CpuFrequencyReader(cpuDir).maxFrequencyKhz())
    }

    @Test
    fun noFrequencyFileIsUnknown() {
        File(cpuDir, "cpu0").mkdirs()

        assertNull(CpuFrequencyReader(cpuDir).maxFrequencyKhz())
    }

    @Test
    fun aMissingDirectoryIsUnknown() {
        assertNull(CpuFrequencyReader(File(cpuDir, "absent")).maxFrequencyKhz())
    }

    @Test
    fun anUnreadableCoreIsSkippedAndTheOthersCount() {
        core("cpu0", "abc")
        core("cpu1", "")
        core("cpu2", "1800000")

        assertEquals(1_800_000, CpuFrequencyReader(cpuDir).maxFrequencyKhz())
    }

    @Test
    fun onlyUnreadableCoresAreUnknown() {
        core("cpu0", "abc")
        core("cpu1", "")

        assertNull(CpuFrequencyReader(cpuDir).maxFrequencyKhz())
    }

    @Test
    fun directoriesThatAreNotCoresAreIgnored() {
        core("cpufreq", "3000000")
        core("cpuidle", "3000000")
        core("cpu0", "1000000")

        assertEquals(1_000_000, CpuFrequencyReader(cpuDir).maxFrequencyKhz())
    }
}
