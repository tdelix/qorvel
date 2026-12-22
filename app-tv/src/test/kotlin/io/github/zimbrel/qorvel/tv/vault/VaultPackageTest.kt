package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.tv.ui.text.HardcodedText
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Nothing in the app leads to the vault, nor makes one: its encryption is to be reviewed first. */
class VaultPackageTest {
    private val root = File(HardcodedText.SOURCE_DIR)

    /** Every source set but the tests: a flavour or a build type could open it as well. */
    private val sources = root.walkTopDown()
        .filter { it.isFile && it.extension in setOf("kt", "java", "xml") && !it.relativeTo(root).path.contains(Regex("^(test|androidTest|\\w+Contract)", RegexOption.IGNORE_CASE)) }
        .toList()

    private fun File.isInPackage() = "/tv/vault/" in invariantSeparatorsPath

    private val inside get() = sources.filter { it.isInPackage() }

    @Test
    fun nothingOutsideThePackageNamesTheVaultOrTheJournal() {
        assertTrue(sources.any { it.name == "SettingsScreen.kt" } && sources.any { it.name == "AndroidManifest.xml" })
        assertTrue(inside.isNotEmpty())
        val names = Regex("""qorvel\.tv\.vault\b|qorvel\.core\.(vault|sync|crypto|backup)\b|\b(VaultScreen|HouseholdVault|NewVault|ShownWords|NewVaultFlow|NewVaultPane|VaultState|ChangeJournal|VaultBackup|VaultRestore|AutomaticBackup)\b|Res\.string\.vault_""")
        assertEquals(emptyList<String>(), sources.filterNot { it.isInPackage() }.filter { names.containsMatchIn(it.readText()) }.map { it.name })
    }

    /** What Android saves of a screen is written to the storage in clear, and so are its logs. */
    @Test
    fun thePackageSavesNothingAndLogsNothing() {
        val saved = Regex("""rememberSaveable|\bSaver\b|SavedState|Bundle|android\.util\.Log|println|\.journal\b|ClipboardManager|LocalClipboard""")
        assertEquals(emptyList<String>(), inside.filter { saved.containsMatchIn(it.readText()) }.map { it.name })
    }
}
