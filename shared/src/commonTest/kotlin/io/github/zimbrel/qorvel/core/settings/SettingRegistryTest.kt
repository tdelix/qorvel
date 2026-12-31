package io.github.zimbrel.qorvel.core.settings

import io.github.zimbrel.qorvel.core.overlay.OverlayRecord
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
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
                "start_screen", "update_channel", "small_window",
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

    /** What each device may have of its own: the profile and its lock are none of it. */
    @Test
    fun everySettingHasItsPlaceInTheRecordOfADevice() {
        fun keys(field: String?) = registry.settings.filter { it.deviceField == field }.map { it.key }.toSet()

        assertEquals(setOf("render_level"), keys("about"))
        assertEquals(registry.settings.filter { !it.isShareable }.map { it.key }.toSet() - "render_level", keys("set"))
        assertEquals(registry.settings.filter { it.isDetachable }.map { it.key }.toSet(), keys("own"))
        assertEquals(setOf("name", "is_child", "pin_hash", "pin_salt", "rating_cap"), keys(null))
        assertEquals(keys(null), registry.settings.filter { it.heading == null }.map { it.key }.toSet())
        assertFailsWith<IllegalArgumentException> { assertNotNull(registry.find("accent")).copy(isMeasured = true) }
    }

    @Test
    fun nothingOfTheHardwareCanBePublished() {
        val ofDevice = registry.settings.filter { !it.isShareable }.map { it.key }
        assertTrue(ofDevice.containsAll(listOf("render_setting", "remote_mapping", "engine", "buffer_size")))
        (ofDevice + SettingRegistry.DEVICE_STATE).forEach { key ->
            listOf(null, "P").forEach { profile -> assertFalse(registry.isPublishable(SharedRecord.Setting(profile, key).encode(), "value"), key) }
        }
        // What it cannot read, or does not know, is of a later version: it is kept for those that know.
        listOf("setting", "setting/P/accent/more", "setting/P/later", "setting/later").forEach { assertTrue(registry.isPublishable(it, "value"), it) }
        assertNull(registry.targetOf(SharedRecord.Setting("P", "later"), "value"))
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
        listOf(SharedRecord.Setting("P", "one") to "value", SharedRecord.Setting(null, "two") to "value", SharedRecord.Setting(null, "one") to "other")
            .forEach { (record, field) -> assertNull(own.targetOf(record, field), "$record") }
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
        assertEquals(SettingRegistry.DEVICE_STATE.toList(), json.getValue("state").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(
            registry.settings.map { listOf(it.heading?.code, it.deviceField) },
            json.getValue("settings").jsonArray.map { setting -> listOf("heading", "field").map { setting.jsonObject.getValue(it).jsonPrimitive.contentOrNull } },
        )
        val places = mapOf(SettingPlace.OWN_RECORD to "setting", SettingPlace.PROFILE to "profile", SettingPlace.LAYOUT to "layout")
        assertEquals(registry.settings.map { places[it.place] }, json.getValue("settings").jsonArray.map { it.jsonObject["place"]?.jsonPrimitive?.content })
        assertEquals(registry.settings.map { setting -> listOf(setting.key, setting.type.code, setting.default.code) to setting.allowed.map { it.code }.toSet() }, told)
    }
}
