package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.DeviceAnswer
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.settings.DeviceCard
import io.github.zimbrel.qorvel.core.settings.DeviceSettingForm
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

/** What a television makes of what is written for it, against the cases that the site writes by, spec/sync/device-settings-v1.json. Fictive values only. */
class DeviceSettingCasesTest : SyncBench() {
    private val told = Json.parseToJsonElement(File(System.getProperty("qorvel.device.cases")).readText()).jsonObject
    private val rounds = told.getValue("rounds").jsonArray.map { round -> round.jsonArray.map { it.jsonObject } }
    private val card = DeviceCard("Fictive TV", "0.1", DeviceSettingForm.OF_A_TV)

    @Test
    fun aTelevisionSaysWhichValuesItHas() = assertEquals(told.getValue("card"), Json.parseToJsonElement(card.settingsToJson()))

    @Test
    fun eachWriteIsAnsweredAsItsCaseSays() = test {
        assertEquals(60, rounds.sumOf { it.size })
        tv.card = card
        tv.profiles.ensureDefault()
        val profile = tv.profiles.current().id
        val source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        exchange()
        val record = "device/${tv.id}"
        fun JsonObject.field() = getValue("field").jsonPrimitive.content.replace("{profile}", profile).replace("{source}", source)

        // Every one that differs at once.
        val differing = rounds.flatMapIndexed { at, round ->
            clock.instant += 1.minutes
            phone.overlay.write(record, round.associate { it.field() to it.value("value") })
            exchange()
            val held = phone.overlay.read(record)
            round.mapNotNull { case ->
                val answer = (held["ack/${case.field()}"]?.value as? OverlayValue.Text)?.let { if (DeviceAnswer.decode(it.value)!!.isApplied) "applied" else "refused" }
                val has = held[case.field()]?.value ?: OverlayValue.Cleared
                "round $at, ${case.field()}: $answer, $has".takeIf { answer != case.getValue("answer").jsonPrimitive.contentOrNull || has != case.value("told") }
            }
        }
        assertEquals(emptyList(), differing)
    }

    private fun JsonObject.value(name: String): OverlayValue {
        val value = getValue(name).jsonPrimitive
        return if (value == JsonNull) OverlayValue.Cleared else if (value.isString) OverlayValue.Text(value.content) else OverlayValue.Integer(value.long)
    }
}
