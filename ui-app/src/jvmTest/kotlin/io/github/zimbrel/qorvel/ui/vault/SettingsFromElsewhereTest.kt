package io.github.zimbrel.qorvel.ui.vault

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.OverlayStore
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.settings.DeviceCard
import io.github.zimbrel.qorvel.core.settings.DeviceSettingForm
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.tv.vault.FoundReading
import io.github.zimbrel.qorvel.ui.TestAppData
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** What another device of the household changes of the settings of a phone and of a PC, in use there without a new launch. Fictive values only. */
class SettingsFromElsewhereTest {
    private fun text(value: String) = OverlayValue.Text(value)

    private fun number(value: Long) = OverlayValue.Integer(value)

    private suspend fun HouseholdOnServer.until(what: String, isSo: suspend () -> Boolean) {
        repeat(300) { if (isSo()) return else delay(100) }
        error("never: $what; the exchanges are ${said()}")
    }

    private suspend fun TestAppData.records() = data.overlayClock.await().let { OverlayStore(data.database.await(), data.vault.await(), it, Dispatchers.IO) }

    /** The record of the device that says it is of [model], once it came here. */
    private suspend fun TestAppData.recordOf(model: String): String? = data.database.await().overlayFieldQueries.selectMentioning("device/").executeAsList()
        .map { it.record_id }.distinct().firstOrNull { records().read(it)["about/model"]?.value == text(model) }

    @Test
    fun eachDeviceSaysWhatItHasAndTakesItAtOnce() = runBlocking(Dispatchers.Default) {
        withTimeout(120_000) {
            HouseholdOnServer().use { storage ->
                with(storage) {
                    val pc = app("PC", "linux", card = DeviceCard("Fictive PC", "1.0", DeviceSettingForm.OF_A_COMPUTER))
                    val words = pc.makeVault()
                    pc.data.firstScreenShown()

                    val touches = AtomicInteger()
                    val phone = app("Phone", "android", card = DeviceCard("Fictive phone", "1.0", DeviceSettingForm.OF_A_PHONE), onIdleStop = touches::incrementAndGet)
                    phone.data.firstScreenShown()
                    assertIs<FoundReading.Found>(checkNotNull(phone.data.household).storages().find(origin, words, isInPlace = false)).vault.use {
                        assertEquals(RestoreOutcome.RESTORED, it.restore(emptySet(), emptyMap(), emptySet(), isInPlace = false))
                    }
                    val source = phone.data.sources.await().add("List", SourceAddress("example.invalid"), SourceSecrets.M3u("http://example.invalid/list.m3u"))
                    assertEquals(4, phone.data.idleStop().first())

                    until("the PC heard of the phone") { pc.recordOf("Fictive phone") != null }
                    until("the phone heard of the PC") { phone.recordOf("Fictive PC") != null }
                    val ofPhone = checkNotNull(pc.recordOf("Fictive phone"))
                    val ofPc = checkNotNull(phone.recordOf("Fictive PC"))
                    // Nobody chose a profile on the phone: it goes on with the oldest one, that of the PC, once it came.
                    val profile = checkNotNull(pc.data.viewers.current.value).profile.id
                    until("the phone has the profile of the PC") { phone.data.viewers.current.value?.profile?.id == profile }
                    pc.records().write(
                        ofPhone,
                        mapOf(
                            "set/idle_stop_hours" to number(2), "set/small_window" to number(0), "set/render_setting" to text(RenderSetting.LIGHT.code),
                            "set/engine.channel/$source/1" to text("libvlc"), "set/screen_margin" to number(3),
                            "own/profile/$profile/accent" to text("#5b7cfa"), "own/profile/$profile/audio_languages" to text("nl,fr"),
                        ),
                    )
                    phone.records().write(ofPc, mapOf("set/idle_stop_hours" to number(0), "set/render_setting" to text(RenderSetting.LIGHT.code), "set/small_window" to number(0), "set/engine.channel/$source/1" to text("libvlc")))

                    until("the engine of the phone is the one chosen") { phone.data.engines.chosen.value == mapOf(Channel(source, "1") to EngineChoice.LIBVLC) }
                    until("its profile has its colour") { phone.data.viewers.current.value?.profile?.accent == "#5b7cfa" }
                    assertEquals(listOf("nl", "fr"), phone.data.viewers.current.value?.profile?.audioLanguages)
                    assertEquals(2, phone.data.idleStop().first())
                    assertEquals(false, phone.data.smallWindow().first())
                    assertEquals(RenderSetting.LIGHT, phone.data.renderSetting().first())
                    assertEquals(1, touches.get(), "a shorter delay does not count the time before")

                    until("the PC never stops by itself") { pc.data.idleStop().first() == null }
                    until("the PC has the level of the effects") { pc.data.renderSetting().first() == RenderSetting.LIGHT }
                    for ((app, key) in listOf(phone to "screen_margin", pc to "small_window", pc to "engine.channel/$source/1")) {
                        assertNull(DeviceSettingStore(app.data.database.await(), app.clock).get(key), key)
                    }
                }
            }
        }
    }
}
