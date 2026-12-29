package io.github.zimbrel.qorvel.core.settings

import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayState
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.RecordChange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Fictive values only. */
class ProfileSettingsTest {
    private var state = stateOf(profile("P"))
    private var at = 1_000L

    private fun profile(id: String) = mapOf("name" to OverlayValue.Text("Viewer"), "created_at" to OverlayValue.Integer(1)).map { (field, value) -> OverlayField("profile/$id", field, value, Hlc(1, 0, "a")) }

    private fun stateOf(fields: List<OverlayField>) = OverlayState().mergedWith(fields, emptyList())

    private fun write(changes: List<RecordChange>) {
        at++
        state = state.mergedWith(changes.map { it as RecordChange.Field }.map { OverlayField(it.recordId, it.field, it.value, Hlc(at, 0, "a")) }, emptyList())
    }

    private fun text(value: String) = OverlayValue.Text(value)

    private val chosen get() = ProfileSettings(state, "P").chosen.filterValues { it != OverlayValue.Cleared }

    private fun set(vararg values: Pair<String, OverlayValue>) = ProfileSettings(state, "P").set(mapOf(*values))

    @Test
    fun whatIsChosenIsWrittenWhereTheRegistrySaysAndTakenBack() {
        val first = assertNotNull(set("accent" to text("#5b7cfa"), "ranking" to text("theme"), "simple_names" to OverlayValue.Integer(0)))
        assertEquals(
            listOf(
                RecordChange.Field("profile/P", "accent", text("#5b7cfa")), RecordChange.Field("layout/P", "ranking", text("theme")),
                RecordChange.Field("layout/P", "simple_names", OverlayValue.Integer(0)),
            ),
            first.changes,
        )
        write(first.changes)
        assertEquals(mapOf("accent" to text("#5b7cfa"), "ranking" to text("theme"), "simple_names" to OverlayValue.Integer(0)), chosen)
        val second = assertNotNull(set("accent" to OverlayValue.Cleared, "ranking" to text("country")))
        write(second.changes)
        assertEquals(mapOf("ranking" to text("country"), "simple_names" to OverlayValue.Integer(0)), chosen)
        write(second.undo)
        assertEquals(mapOf("accent" to text("#5b7cfa"), "ranking" to text("theme"), "simple_names" to OverlayValue.Integer(0)), chosen)
        write(first.undo)
        assertEquals(emptyMap(), chosen)
    }

    /** Writing what is there already would win over what another device chooses meanwhile. */
    @Test
    fun whatIsChosenAlreadyIsNotWrittenAgain() {
        write(assertNotNull(set("background" to text("ink"))).changes)
        val again = assertNotNull(set("background" to text("ink"), "ui_language" to text("nl")))
        assertEquals(listOf("ui_language"), again.changes.map { (it as RecordChange.Field).field })
        assertEquals(listOf("ui_language"), again.undo.map { (it as RecordChange.Field).field })
    }

    /** A record of its colours alone would never be received whole. */
    @Test
    fun nothingIsWrittenForAProfileThatIsGone() {
        assertNull(ProfileSettings(state, "Q").set(mapOf("accent" to text("#5b7cfa"))))
    }

    @Test
    fun whatLocksTheProfileWhatIsOfADeviceAndWhatIsOfAnotherTypeAreRefused() {
        assertEquals(
            listOf("ui_language", "audio_languages", "subtitle_languages", "accent", "background", "ranking", "group_mode", "group_variants", "simple_names", "show_numbers"),
            ProfileSettings(state, "P").chosen.keys.toList(),
        )
        listOf(
            "is_child" to OverlayValue.Integer(0), "pin_hash" to OverlayValue.Cleared, "rating_cap" to OverlayValue.Cleared, "name" to text("Other"),
            "render_setting" to text("light"), "later" to text("x"), "accent" to OverlayValue.Integer(1), "show_numbers" to text("1"), "show_numbers" to OverlayValue.Integer(2),
        ).forEach { value -> assertFailsWith<IllegalArgumentException>("$value") { set(value) } }
    }

    @Test
    fun aFreeAccentIsOfItsHue() {
        assertEquals(listOf("#da4e4e", "#4eda4e", "#4e4eda"), listOf(0, 120, 240).map(ProfileAccents::ofHue))
        assertEquals(ProfileAccents.ofHue(40), ProfileAccents.ofHue(400))
    }
}
