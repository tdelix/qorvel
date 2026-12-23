package io.github.zimbrel.qorvel.core.settings

import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingRegistryTest {
    private val registry = SettingRegistry.ALL

    /** Written out: moving a setting to another scope is a choice, not a slip. */
    @Test
    fun everySettingHasItsScopes() {
        fun keys(vararg allowed: SettingScope) = registry.settings.filter { it.allowed == allowed.toSet() }.map { it.key }.toSet()

        assertEquals(
            setOf(
                "render_setting", "render_level", "screen_margin", "remote_mapping", "double_press_millis", "engine", "buffer_size", "idle_stop_hours",
                "start_screen", "update_channel",
            ),
            keys(SettingScope.DEVICE),
        )
        assertEquals(setOf("name", "is_child", "pin_hash", "pin_salt", "rating_cap"), keys(SettingScope.PROFILE))
        assertEquals(
            setOf(
                "ui_language", "audio_languages", "subtitle_languages", "accent", "background", "ranking", "group_mode", "group_variants", "simple_names",
                "show_numbers",
            ),
            keys(SettingScope.PROFILE, SettingScope.DEVICE),
        )
        assertTrue(registry.settings.all { it.default == if (it.isShareable) SettingScope.PROFILE else SettingScope.DEVICE })
        assertEquals(emptySet(), registry.settings.map { it.key }.toSet() intersect SettingRegistry.DEVICE_STATE)
    }

    @Test
    fun nothingOfTheHardwareCanBePublished() {
        val ofDevice = registry.settings.filter { !it.isShareable }.map { it.key }
        assertTrue(ofDevice.containsAll(listOf("render_setting", "remote_mapping", "engine", "buffer_size")))
        (ofDevice + SettingRegistry.DEVICE_STATE + "later").forEach { key ->
            listOf(null, "P").forEach { profile -> assertFalse(registry.isPublishable(SharedRecord.Setting(profile, key).encode(), "value"), key) }
        }
        // Nor under a name this version cannot read.
        listOf("setting", "setting/P/accent/more", "setting/50%").forEach { assertFalse(registry.isPublishable(it, "value"), it) }
        ofDevice.forEach { key -> assertFailsWith<IllegalArgumentException> { SettingTarget(assertNotNull(registry.find(key)), "P") } }
    }

    @Test
    fun aSettingOfAnyScopeHasItsRecord() {
        val household = Setting("one", SettingType.TEXT, SettingScope.HOUSEHOLD, setOf(SettingScope.HOUSEHOLD, SettingScope.DEVICE), SettingPlace.OWN_RECORD)
        val profile = Setting("two", SettingType.TEXT, SettingScope.PROFILE, setOf(SettingScope.PROFILE), SettingPlace.OWN_RECORD)
        val own = SettingRegistry(listOf(household, profile))

        assertEquals(SharedRecord.Setting(null, "one"), SettingTarget(household, null).record)
        assertEquals(SharedRecord.Setting("P", "two"), SettingTarget(profile, "P").record)
        assertEquals(SettingTarget(household, null), own.targetOf(SharedRecord.Setting(null, "one"), "value"))
        assertTrue(own.isPublishable("setting/one", "value") && own.isPublishable("setting/P/two", "value"))
        // Of another scope, or another field.
        listOf("setting/P/one" to "value", "setting/two" to "value", "setting/one" to "other").forEach { (id, field) -> assertFalse(own.isPublishable(id, field), id) }
        assertFailsWith<IllegalArgumentException> { SettingTarget(household, "P") }
        assertFailsWith<IllegalArgumentException> { SettingTarget(profile, null) }

        registry.settings.filter { it.isShareable }.forEach { setting ->
            val target = SettingTarget(setting, "P")
            assertEquals(target, registry.targetOf(target.record, target.field))
        }
        assertEquals(OverlayRecord.Layout("P") to "ranking", SettingTarget(assertNotNull(registry.find("ranking")), "P").let { it.record to it.field })
        assertNull(registry.targetOf(OverlayRecord.Layout("P"), "accent"))
        assertTrue(registry.isPublishable("channel_meta/S/K", "name") && registry.isPublishable("later/x", "y"))
    }

    @Test
    fun aRegistryThatContradictsItselfIsRefused() {
        val both = setOf(SettingScope.HOUSEHOLD, SettingScope.PROFILE)
        assertFailsWith<IllegalArgumentException> { Setting("a", SettingType.TEXT, SettingScope.PROFILE, setOf(SettingScope.DEVICE), SettingPlace.OWN_RECORD) }
        assertFailsWith<IllegalArgumentException> { Setting("a", SettingType.TEXT, SettingScope.PROFILE, both, SettingPlace.OWN_RECORD) }
        assertFailsWith<IllegalArgumentException> { Setting("a", SettingType.TEXT, SettingScope.HOUSEHOLD, setOf(SettingScope.HOUSEHOLD), SettingPlace.LAYOUT) }
        assertFailsWith<IllegalArgumentException> { Setting("a", SettingType.TEXT, SettingScope.DEVICE, both - SettingScope.PROFILE + SettingScope.DEVICE, SettingPlace.OWN_RECORD) }
        val one = assertNotNull(registry.find("ranking"))
        assertFailsWith<IllegalArgumentException> { SettingRegistry(listOf(one, one)) }
    }

    @Test
    fun theJsonTellsTheSameAsTheCode() {
        val json = Json.parseToJsonElement(registry.toJson()).jsonObject

        assertEquals(1, json.getValue("version").jsonPrimitive.int)
        val told = json.getValue("settings").jsonArray.map { it.jsonObject }.map { setting ->
            fun text(name: String) = setting.getValue(name).jsonPrimitive.content
            listOf(text("key"), text("type"), text("default")) to setting.getValue("allowed").jsonArray.map { it.jsonPrimitive.content }.toSet()
        }
        assertEquals(registry.settings.map { setting -> listOf(setting.key, setting.type.code, setting.default.code) to setting.allowed.map { it.code }.toSet() }, told)
    }
}
