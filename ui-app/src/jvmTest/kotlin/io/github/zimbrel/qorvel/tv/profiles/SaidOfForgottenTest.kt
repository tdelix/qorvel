package io.github.zimbrel.qorvel.tv.profiles

import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.pin_failed
import io.github.zimbrel.qorvel.resources.pin_forgotten_erase
import io.github.zimbrel.qorvel.resources.pin_forgotten_leave
import io.github.zimbrel.qorvel.resources.pin_forgotten_words
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_keys
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_part
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_removed
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_unreadable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration

/** What is said of a forgotten PIN. Fictive values only. */
class SaidOfForgottenTest {
    private val asked = PinWords.Asked({ _, _ -> }, { _, _ -> false })
    private val leaving = PinWay.Leaving(listOf(ViewerProfile("aunt", "Aunt", null, hasPin = true))) { PinSource({ null }, { Duration.ZERO }) }

    @Test
    fun theDataIsLeftToEraseWithoutAVaultAlone() {
        assertEquals(listOf(Res.string.pin_forgotten_erase), saidOfForgotten(PinWay.None, PinWords.NoVault))
        listOf(asked, PinWords.Unreadable, PinWords.KeysNotKept, PinWords.Removed, PinWords.InPart, null).forEach { assertFalse(Res.string.pin_forgotten_erase in saidOfForgotten(PinWay.None, it), "$it") }
    }

    @Test
    fun theWordsAreOfferedBesideTheOtherAdults() {
        assertEquals(listOf(Res.string.pin_forgotten_leave, Res.string.pin_forgotten_words), saidOfForgotten(leaving, asked))
        assertEquals(listOf(Res.string.pin_forgotten_leave), saidOfForgotten(leaving, PinWords.NoVault))
        assertEquals(listOf(Res.string.pin_forgotten_words), saidOfForgotten(PinWay.None, asked))
    }

    @Test
    fun aDeviceThatMayNotTakeThemSaysWhy() {
        assertEquals(listOf(Res.string.pin_forgotten_words_unreadable), saidOfForgotten(PinWay.None, PinWords.Unreadable))
        assertEquals(listOf(Res.string.pin_forgotten_words_keys), saidOfForgotten(PinWay.None, PinWords.KeysNotKept))
        assertEquals(listOf(Res.string.pin_forgotten_words_removed), saidOfForgotten(PinWay.None, PinWords.Removed))
        assertEquals(listOf(Res.string.pin_forgotten_words_part), saidOfForgotten(PinWay.None, PinWords.InPart))
        assertEquals(listOf(Res.string.pin_failed), saidOfForgotten(PinWay.None, null))
    }
}
