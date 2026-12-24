package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayField
import io.github.zimbrel.qorvel.core.overlay.OverlayState
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.RecordChange
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.settings.ProfileSettings
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** What the site writes when a setting of a profile is chosen there, against what the app writes for the same choice, and what a TV that receives it then does. Fictive values only. */
class SettingsForReadersTest : SyncBench() {
    private lateinit var viewer: String

    @Test
    fun aSettingOfTheSiteIsThatOfTheApp() = scope.runTest {
        tv = JournalBench.launch(driver(), clock, io)
        phone = JournalBench.launch(driver(), clock, io, PHONE, "Phone")
        tv.profiles.ensureDefault()
        viewer = tv.profiles.current().id
        // Without one, what the app writes is noted nowhere.
        tv.makeVault()
        phone.hear(tv.read())

        val mine = tv.editor.profile(viewer)
        same("its language", "ui_language" to text("nl")) { tv.profiles.setUiLanguage(viewer, "nl") }
        same("its tracks", "audio_languages" to text("it"), "subtitle_languages" to text("")) { tv.profiles.setTrackLanguages(viewer, listOf("it"), emptyList()) }
        same("its colours", "accent" to text("#5b7cfa"), "background" to text("ink")) { tv.profiles.setColors(viewer, "#5b7cfa", "ink") }
        same("the original accent", "accent" to OverlayValue.Cleared) { tv.profiles.setColors(viewer, null, "ink") }
        same("its ranking", "ranking" to text("country_theme")) { mine.setRanking(ChannelRanking.COUNTRY_THEME).issued() }
        same("its groups", "group_mode" to text("global")) { mine.setGroupMode(GroupMode.GLOBAL).issued() }
        same("its qualities", "group_variants" to OverlayValue.Integer(0)) { mine.setVariantsGrouped(false).issued() }
        same("its names", "simple_names" to OverlayValue.Integer(0)) { mine.setNamesSimplified(false).issued() }
        same("its numbers", "show_numbers" to OverlayValue.Integer(1)) { mine.setNumbersShown(true).issued() }
        assertEquals(ProfileSettings(tv.read(), viewer).chosen.keys, seen, "a setting that no case is of")
    }

    private val seen = mutableSetOf<String>()

    /** Chooses [values] on the site for the phone, then on the TV by [app]; taken back, the phone is as it was. */
    private suspend fun same(name: String, vararg values: Pair<String, OverlayValue>, app: suspend () -> Unit) {
        seen += values.map { it.first }
        val before = tv.read()
        val (former, formerLayout) = phone.profiles.current() to phone.editor.profile(viewer).layout()
        val gesture = assertNotNull(ProfileSettings(before, viewer).set(mapOf(*values)), name)
        app()
        clock.instant += 1.seconds
        val new = tv.read().fields - before.fields
        assertEquals(new.map { RecordChange.Field(it.recordId, it.field, it.value) }.toSet(), gesture.changes.toSet(), name)

        phone.take(gesture.changes)
        assertEquals(tv.profiles.current(), phone.profiles.current(), name)
        assertEquals(tv.editor.profile(viewer).layout(), phone.editor.profile(viewer).layout(), name)
        val after = phone.profiles.current() to phone.editor.profile(viewer).layout()
        assertNotEquals(former to formerLayout, after, "$name changes nothing")
        phone.take(gesture.undo)
        assertEquals(former to formerLayout, phone.profiles.current() to phone.editor.profile(viewer).layout(), "$name, undone")
        phone.take(gesture.changes)
    }

    private fun text(value: String) = OverlayValue.Text(value)

    /** What it shares, all that waits being dated. */
    private suspend fun JournalBench.read(): OverlayState {
        assertEquals(SealOutcome.DONE, journal.dateWaiting())
        return SharedStateReader(database, secrets, SettingRegistry.ALL, io).read { }.first.let { OverlayState().mergedWith(it.fields, it.entries) }
    }

    private suspend fun JournalBench.hear(state: OverlayState) = assertTrue(receiver.receive(ReceivedRecords(state.fields.toList(), state.entries.toList())))

    private suspend fun JournalBench.take(changes: List<RecordChange>) {
        clock.instant += 1.seconds
        val at = Hlc(clock.instant.toEpochMilliseconds(), 0, "site")
        hear(OverlayState().mergedWith(changes.map { it as RecordChange.Field }.map { OverlayField(it.recordId, it.field, it.value, at) }, emptyList()))
    }
}
