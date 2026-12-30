package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.vault.JoinReading
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_storage_former_words
import io.github.zimbrel.qorvel.resources.vault_storage_newer_format
import io.github.zimbrel.qorvel.resources.vault_storage_not_the_vault
import org.junit.Assert.assertEquals
import org.junit.Test

/** What stops the words on a storage is told for what it is: what is to be done differs. */
class StorageRefusalsTest {
    @Test
    fun aNewerFormatFormerWordsAndAnotherVaultAreNotToldAlike() {
        assertEquals(Opening.Refused(Res.string.vault_storage_newer_format), JoinReading.NewerFormat.asRefusal())
        assertEquals("others are to be typed", Opening.Refused(Res.string.vault_storage_former_words, isForOtherWords = true), JoinReading.FormerWords.asRefusal())
        assertEquals(Opening.Refused(Res.string.vault_storage_not_the_vault), JoinReading.NotTheVault.asRefusal())
    }
}
