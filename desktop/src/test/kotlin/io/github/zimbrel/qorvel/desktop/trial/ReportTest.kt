package io.github.zimbrel.qorvel.desktop.trial

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReportTest {
    @Test
    fun noAddressFolderNorNameIsWritten() {
        val text = "Error at http://127.0.0.1:4000/live.ts in /home/jeanne/.cache/mpv/x on Ordi for jeanne"
        val cleaned = Report.clean(text, listOf("jeanne", "ordi"))
        assertEquals("Error at (masqué) in (masqué) on (masqué) for (masqué)", cleaned)
    }

    @Test
    fun versionsAndMeasuresAreLeftAsTheyAre() {
        val text = "mpv 0.40.0, API 2.5, FFmpeg 7.1.1-1ubuntu4 | vaapi-copy [gpu/x11egl] | 1920 × 1080 à 60 Hz"
        assertEquals(text, Report.clean(text, listOf("jeanne", "a")))
    }

    @Test
    fun aMeasureIsALineUnderItsColumns() {
        val file = Files.createTempFile("report", ".txt")
        try {
            val report = Report(file)
            report.head()
            report.measure(Measure("h264 1080p50 TS", 412, 87.4, null, 500, 497, null, 310, "non", 1))
            val (head, line) = Files.readAllLines(file)
            assertEquals(head.split(" | ").size, line.split(" | ").size)
            assertTrue(line.contains("412") && line.contains("87") && line.contains("497"), line)
        } finally {
            Files.delete(file)
        }
    }

    @Test
    fun theComputerIsToldWithoutItsUser() {
        val told = Machine.description().joinToString("\n")
        assertFalse(told.contains(System.getProperty("user.home")), told)
        assertTrue(Machine.memory()!! > 0)
        assertTrue(Machine.work().all!! > 0)
    }
}
