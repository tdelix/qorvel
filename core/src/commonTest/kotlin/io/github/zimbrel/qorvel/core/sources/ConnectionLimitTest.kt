package io.github.zimbrel.qorvel.core.sources

import kotlin.test.Test
import kotlin.test.assertEquals

class ConnectionLimitTest {

    @Test
    fun only403And509SayThatTheLimitIsReached() {
        val statuses = listOf(400, 401, 403, 404, 429, 500, 502, 503, 509)

        assertEquals(listOf(403, 509), statuses.filter(ConnectionLimit::isReached))
    }
}
