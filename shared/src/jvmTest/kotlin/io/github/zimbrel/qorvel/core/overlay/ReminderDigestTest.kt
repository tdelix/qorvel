package io.github.zimbrel.qorvel.core.overlay

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** The digests of spec/sync/merge-v1.json name a reminder: whoever writes one computes it with its own library. */
class ReminderDigestTest {
    @Test
    fun theDigestsToldThereAreThoseOfTheirTextsAndNameARecord() {
        val cases = Json.parseToJsonElement(MERGE_CASES).jsonObject.getValue("reminders").jsonArray.map { it.jsonObject }
        assertEquals(cases.size, cases.map { it.getValue("sha256") }.toSet().size)
        cases.forEach { case ->
            val digest = MessageDigest.getInstance("SHA-256").digest(case.getValue("identity").jsonPrimitive.content.encodeToByteArray()).toHexString()
            assertEquals(case.getValue("sha256").jsonPrimitive.content, digest)
            assertNotNull(OverlayRecord.decode(SharedRecord.Reminder("P", "S", digest).encode()))
        }
    }
}
