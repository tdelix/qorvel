package io.github.zimbrel.qorvel.core.export

import kotlin.test.Test
import kotlin.test.assertEquals

class ChannelCsvTest {

    @Test
    fun plainValuesAreWrittenAsTheyAreAndMissingOnesEmpty() {
        assertEquals("Salon,Channel 1,,12", ChannelCsv.line(listOf("Salon", "Channel 1", null, "12")))
    }

    @Test
    fun aValueWithACommaAQuoteOrALineBreakIsQuotedItsQuotesDoubled() {
        assertEquals(
            "\"News, live\",\"The \"\"First\"\"\",\"Two\nlines\",\"Back\rhere\"",
            ChannelCsv.line(listOf("News, live", "The \"First\"", "Two\nlines", "Back\rhere")),
        )
    }

    /** A spreadsheet would take what a provider named a channel for a formula to run. */
    @Test
    fun aValueThatASpreadsheetWouldReadAsAFormulaIsNotOne() {
        assertEquals("'=1+1,'+33,'-x,'@sum,\"'=a,b\"", ChannelCsv.line(listOf("=1+1", "+33", "-x", "@sum", "=a,b")))
    }

    @Test
    fun theHeaderNamesEachColumn() {
        assertEquals(
            "source,channel,group,number,tvg_id,country,country_origin,theme,theme_origin,adult,hidden,guide,programmes,programmes_with_category,guide_category,radio,shown_name",
            ChannelCsv.line(ChannelCsv.HEADER),
        )
    }
}
