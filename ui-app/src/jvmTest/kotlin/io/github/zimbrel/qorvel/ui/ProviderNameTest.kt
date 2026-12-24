package io.github.zimbrel.qorvel.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class ProviderNameTest {
    @Test
    fun theNameIsWrappedInAnIsolateAndKeepsItsText() {
        val isolated = providerName("Stade+")

        assertEquals('⁨', isolated.first())
        assertEquals('⁩', isolated.last())
        assertEquals("Stade+", isolated.substring(1, isolated.length - 1))
    }

    @Test
    fun anEmptyNameStaysEmpty() {
        assertEquals("", providerName(""))
    }
}
