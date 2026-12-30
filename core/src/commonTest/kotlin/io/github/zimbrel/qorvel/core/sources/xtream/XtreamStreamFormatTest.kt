package io.github.zimbrel.qorvel.core.sources.xtream

import kotlin.test.Test
import kotlin.test.assertEquals

class XtreamStreamFormatTest {

    @Test
    fun theOverrideWinsOverTheAutomaticChoiceWhichWinsOverTs() {
        assertEquals(XtreamStreamFormat.HLS, XtreamStreamFormat.effective(override = XtreamStreamFormat.HLS, automatic = XtreamStreamFormat.TS))
        assertEquals(XtreamStreamFormat.TS, XtreamStreamFormat.effective(override = XtreamStreamFormat.TS, automatic = XtreamStreamFormat.HLS))
        assertEquals(XtreamStreamFormat.HLS, XtreamStreamFormat.effective(override = null, automatic = XtreamStreamFormat.HLS))
        assertEquals(XtreamStreamFormat.TS, XtreamStreamFormat.effective(override = null, automatic = null))
    }

    @Test
    fun tsIsChosenUnlessOnlyHlsIsAnnounced() {
        assertEquals(XtreamStreamFormat.TS, XtreamStreamFormat.automatic(setOf(XtreamStreamFormat.HLS, XtreamStreamFormat.TS)))
        assertEquals(XtreamStreamFormat.TS, XtreamStreamFormat.automatic(setOf(XtreamStreamFormat.TS)))
        assertEquals(XtreamStreamFormat.HLS, XtreamStreamFormat.automatic(setOf(XtreamStreamFormat.HLS)))
        assertEquals(XtreamStreamFormat.TS, XtreamStreamFormat.automatic(emptySet()))
    }
}
