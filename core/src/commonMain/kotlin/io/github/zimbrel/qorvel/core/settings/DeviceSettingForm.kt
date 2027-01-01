package io.github.zimbrel.qorvel.core.settings

import io.github.zimbrel.qorvel.core.device.IdleStopStore
import io.github.zimbrel.qorvel.core.device.RenderLevelStore
import io.github.zimbrel.qorvel.core.device.RenderSetting
import io.github.zimbrel.qorvel.core.device.ScreenMarginStore
import io.github.zimbrel.qorvel.core.device.SmallWindowStore
import io.github.zimbrel.qorvel.core.device.StartScreen
import io.github.zimbrel.qorvel.core.device.StartScreenStore
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.remote.MappingImport
import io.github.zimbrel.qorvel.core.remote.RemoteMappingFile
import io.github.zimbrel.qorvel.core.remote.RemoteStore
import io.github.zimbrel.qorvel.core.update.UpdateChannel
import io.github.zimbrel.qorvel.core.update.UpdateChannelStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * How a setting of a device, under [key] in `device_setting`, is told to the others, and what of theirs may take its place there. [choices] says the values
 * that this device can have, for whoever sets it from elsewhere.
 *
 * @property isOfChannels there is one for each channel, under [key], a dot and the channel.
 * @property told what the stored text says; `null` for one that the app does not read, which is as if nothing was chosen.
 * @property stored the text that the app is to find for a value; `null` for one that it cannot have.
 */
class DeviceSettingForm internal constructor(
    val key: String,
    val choices: JsonObject,
    val isOfChannels: Boolean = false,
    internal val told: (String) -> OverlayValue?,
    internal val stored: (OverlayValue) -> String?,
) {
    companion object {
        /** Those that the app on a TV has a screen for. A device leaves out those it has no use for. */
        val OF_A_TV: List<DeviceSettingForm> = listOf(
            among(RenderLevelStore.SETTING_KEY, RenderSetting.entries.map { it.code }),
            within(ScreenMarginStore.SETTING_KEY, ScreenMarginStore.RANGE.first.toLong()..ScreenMarginStore.RANGE.last),
            remoteMapping(),
            within(RemoteStore.DOUBLE_PRESS_KEY, RemoteStore.DOUBLE_PRESS_RANGE),
            among("engine", listOf("media3", "libvlc"), isOfChannels = true),
            idleStop(),
            among(StartScreenStore.SETTING_KEY, StartScreen.entries.map { it.id }),
            among(UpdateChannelStore.SETTING_KEY, UpdateChannel.entries.map { it.code }),
        )

        /** Those of a phone or a tablet, in the same way. */
        val OF_A_PHONE: List<DeviceSettingForm> =
            OF_A_TV.filter { it.key in setOf(RenderLevelStore.SETTING_KEY, "engine", IdleStopStore.SETTING_KEY, StartScreenStore.SETTING_KEY, UpdateChannelStore.SETTING_KEY) } + smallWindow()

        /** Those of a computer: its engine is its own, and is not chosen. */
        val OF_A_COMPUTER: List<DeviceSettingForm> = OF_A_TV.filter { it.key in setOf(RenderLevelStore.SETTING_KEY, IdleStopStore.SETTING_KEY, StartScreenStore.SETTING_KEY) }

        /** Told as the other settings that are on or off are: 1 or 0. */
        private fun smallWindow() = DeviceSettingForm(
            SmallWindowStore.SETTING_KEY,
            rangeOf(0L..1L),
            told = { text -> text.toBooleanStrictOrNull()?.let { OverlayValue.Integer(if (it) 1 else 0) } },
            stored = { value -> (value as? OverlayValue.Integer)?.value?.takeIf { it in 0L..1L }?.let { "${it == 1L}" } },
        )

        private fun among(key: String, codes: List<String>, isOfChannels: Boolean = false) = DeviceSettingForm(
            key,
            buildJsonObject { putJsonArray("among") { codes.forEach { add(JsonPrimitive(it)) } } },
            isOfChannels,
            told = { text -> text.takeIf { it in codes }?.let(OverlayValue::Text) },
            stored = { value -> (value as? OverlayValue.Text)?.value?.takeIf { it in codes } },
        )

        /** Brought back within [range], as the app does with what is typed. */
        private fun within(key: String, range: LongRange) = DeviceSettingForm(
            key,
            rangeOf(range),
            told = { text -> text.toLongOrNull()?.let { OverlayValue.Integer(it.coerceIn(range)) } },
            stored = { value -> (value as? OverlayValue.Integer)?.value?.coerceIn(range)?.toString() },
        )

        /** The app keeps an empty text for never, which the others know as 0. */
        private fun idleStop(): DeviceSettingForm {
            val hours = 0L..IdleStopStore.HOURS.last
            return DeviceSettingForm(
                IdleStopStore.SETTING_KEY,
                rangeOf(hours),
                told = { text -> OverlayValue.Integer(text.toLongOrNull()?.takeIf { it in hours } ?: 0) },
                stored = { value -> (value as? OverlayValue.Integer)?.value?.takeIf { it in hours }?.let { if (it == 0L) "" else "$it" } },
            )
        }

        /** It is read again each time that something is kept on the device: a longer one written elsewhere is not taken. */
        private const val MAX_MAPPING_BYTES = 64 * 1024

        /** Read before it is kept: the app would otherwise go back to the keys it came with. What [RemoteMappingFile.restore] leaves out is not kept. */
        private fun remoteMapping() = DeviceSettingForm(
            RemoteStore.MAPPING_KEY,
            buildJsonObject { put("format", RemoteMappingFile.FORMAT) },
            told = { text -> if (RemoteMappingFile.restore(text) is MappingImport.Accepted) OverlayValue.Text(text) else null },
            stored = { value ->
                val text = (value as? OverlayValue.Text)?.value?.takeIf { it.isWithin(MAX_MAPPING_BYTES) }
                when (val read = text?.let(RemoteMappingFile::restore)) {
                    is MappingImport.Accepted -> if (read.dropped.isEmpty()) text else RemoteMappingFile.encode(read.mapping)
                    else -> null
                }
            },
        )

        private fun rangeOf(range: LongRange) = buildJsonObject {
            put("from", range.first)
            put("to", range.last)
        }
    }
}

/** What a device says of itself to those that set it from elsewhere: its [model], the version of its app and the settings that this version knows. */
class DeviceCard(val model: String, val appVersion: String, val settings: List<DeviceSettingForm>) {
    internal fun settingsToJson(): String = JsonObject(settings.sortedBy { it.key }.associate { it.key to it.choices }).toString()
}

/** Whether this text takes [bytes] at most, in UTF-8. */
internal fun String.isWithin(bytes: Int): Boolean = length <= bytes && encodeToByteArray().size <= bytes
