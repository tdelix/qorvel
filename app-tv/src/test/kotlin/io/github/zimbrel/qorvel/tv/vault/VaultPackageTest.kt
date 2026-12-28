package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.tv.ui.text.HardcodedText
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The settings alone lead to the vault, and only once it is offered, which it is not; nothing exchanges with a storage otherwise. */
class VaultPackageTest {
    private val root = File(HardcodedText.SOURCE_DIR)

    /** The app, and the modules it is made of that have screens or play a stream. */
    private val roots = listOf(root, File("../ui-app/src"), File("../app-mobile/src"), File("../player/src"))

    /** Every source set but the tests: a flavour or a build type could open it as well. */
    private val sources = roots.flatMap { root ->
        val ofTests = Regex("^(test|\\w*Test/|\\w+Contract)", RegexOption.IGNORE_CASE)
        root.walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "java", "xml") && !ofTests.containsMatchIn(it.relativeTo(root).invariantSeparatorsPath) }
            .toList()
            .also { assertTrue(root.path, it.isNotEmpty()) }
    }

    private fun File.isInPackage() = "/tv/vault/" in invariantSeparatorsPath

    private val inside get() = sources.filter { it.isInPackage() }

    /** What the settings open the vault by, and what the app has of its exchange, of that of its settings, of the sources that come by it and of what the household has twice. */
    private val door = Regex("""import io\.github\.zimbrel\.qorvel\.tv\.vault\.(IS_VAULT_OFFERED|VaultAccess|VaultHost|deviceVault|settingExchange|householdExchange|ExchangeParts|SourceWork|StorageClient|clockGuard|TwinParts|TwinsInTheApp|twinsEntry)\n""")

    private fun File.withoutTheDoor() = readText().replace(door, "")

    @Test
    fun theVaultIsNotOffered() {
        assertFalse(IS_VAULT_OFFERED)
        val through = sources.filterNot { it.isInPackage() }.filter { door.containsMatchIn(it.readText()) }.map { it.name }
        assertEquals(setOf("AppGraph.kt", "SettingsScreen.kt", "SettingsSource.kt"), through.toSet())
        // Nobody but a test says otherwise than the constant.
        assertEquals(listOf("AppGraph.kt"), sources.filter { "offersVault" in it.readText() }.map { it.name })
        assertEquals(listOf("AppGraph.kt"), sources.filter { "deviceVault(" in it.readText() && !it.isInPackage() }.map { it.name })
        // The one that makes an exchange is made with the vault, which there is none of.
        val graph = File(root, "main/kotlin/io/github/zimbrel/qorvel/tv/AppGraph.kt").readText()
        assertTrue(Regex("""private val heldVault = if \(offersVault\) \{\s+deviceVault\([^\n]*\n\s+householdExchange\(""").containsMatchIn(graph))
        assertEquals(1, Regex("""\bhouseholdExchange\(""").findAll(graph).count())
        // One client for all that is asked of a storage, made with the same vault.
        assertEquals(1, sources.sumOf { file -> Regex("""(?<!class )\bStorageClient\(""").findAll(file.readText()).count() })
        assertTrue(Regex("""deviceVault\([^\n]*\bStorageClient\(""").containsMatchIn(graph))
    }

    /** Opened, it writes the settings of the device for the others: the exchange of the vault alone asks for it. */
    @Test
    fun theExchangeOfTheVaultAloneOpensThatOfTheSettings() {
        fun naming(name: String) = sources.flatMap { file ->
            file.readLines().filter { Regex("\\b$name\\b").containsMatchIn(it) && !it.startsWith("import ") }.map { "${file.name}: ${it.trim()}" }
        }
        assertEquals(
            listOf("AppGraph.kt: val deviceSettings: Opening<DeviceSettingExchange> = Opening(scope) {") + naming("deviceSettings").filter { "authorClock.await(), deviceSettings.await()," in it },
            naming("deviceSettings").sortedByDescending { "Opening<" in it },
        )
        assertEquals(2, naming("deviceSettings").size)
        assertEquals(setOf("AppGraph.kt: settingExchange(", "SettingExchange.kt: internal fun settingExchange("), naming("settingExchange").toSet())
        assertEquals(listOf("SettingExchange.kt"), sources.filter { Regex("""(?<!class )\bAuthorClockGuard\(""").containsMatchIn(it.readText()) }.map { it.name })
        assertEquals(1, sources.sumOf { file -> Regex("""(?<!fun )\bclockGuard\(""").findAll(file.readText()).count() })
    }

    /** The screen of the vault leads to that of its storage, and nothing else does. */
    @Test
    fun theStorageIsReachedByTheVaultAlone() {
        val named = inside.flatMap { file -> file.readLines().filter { Regex("""\bStorageScreen\(""").containsMatchIn(it) }.map { file.name } }
        assertEquals(listOf("StorageScreen.kt", "VaultAccess.kt"), named.sorted())
    }

    /** What reaches a storage or a backup writes the vault, which an exchange under way would write over: neither can be made without the exchange to stop. */
    @Test
    fun whatWritesTheVaultIsMadeWithTheExchangeToStop() {
        for (name in listOf("DeviceStorages", "DeviceRestores")) {
            val named = inside.flatMap { it.readLines() }.filter { Regex("\\b$name\\(").containsMatchIn(it) }
            assertEquals(name, listOf(false, true), named.map { it.endsWith(".aside(exchange)") }.sorted())
            assertTrue(name, "private class $name(" in named)
        }
    }

    @Test
    fun nothingElseOutsideThePackageNamesTheVaultOrTheJournal() {
        assertTrue(sources.any { it.name == "SettingsScreen.kt" } && sources.any { it.name == "AndroidManifest.xml" })
        assertTrue(inside.isNotEmpty())
        val names = Regex("""qorvel\.tv\.vault\b|qorvel\.core\.(vault|sync|crypto|backup)\b|qorvel\.(syncclient|spec)\b|""" +
            """\b(VaultScreen|HouseholdVault|NewVault|ShownWords|NewVaultFlow|NewVaultPane|VaultState|ChangeJournal|SyncEngine|SyncState|JournalStorage|AuthorClockGuard|ClockSkewStore|VaultBackup|VaultRestore|AutomaticBackup|BackupFiles|BackupFolders?|BackupScreen|BackupFlow|BackupOpening|BackupPlaces?|DeviceBackups|DocumentBackupFolder|TypedWords|RestoreFlow|RestorePane|Restores|[dD]eviceRestores|FoundVault|ReadFolder|StorageScreen|StoragePane|StorageFlow|Storages|[dD]eviceStorages|VaultOnStorage|JoinByWords|JoinByShortCode|ShortCodePane|ShortCodes|MetDevice)\b|Res\.string\.vault_""")
        assertEquals(emptyList<String>(), sources.filterNot { it.isInPackage() }.filter { names.containsMatchIn(it.withoutTheDoor()) }.map { it.name })
    }

    /** What Android saves of a screen is written to the storage in clear, and so are its logs. */
    @Test
    fun thePackageSavesNothingAndLogsNothing() {
        val saved = Regex("""rememberSaveable|\bSaver\b|SavedState|Bundle|android\.util\.Log|println|\.journal\b|ClipboardManager|LocalClipboard""")
        assertEquals(emptyList<String>(), inside.filter { saved.containsMatchIn(it.readText()) }.map { it.name })
    }

    /** What talks to a storage is in the app of the TV alone, and the server in none: tests alone run it, those of the core and those that two emulators play. */
    @Test
    fun theAppOfTheTvAloneHasTheClientOfAStorageAndNoneHasTheServer() {
        val modules = File(root, "../..")
        for (module in listOf("app-tv", "app-mobile", "ui-app", "desktop", "player", "core", "shared", "resources")) {
            val written = File(modules, "$module/build.gradle.kts").readText()
            val build = when (module) {
                "core" -> written.replace(Regex("""\bjvmTest\.dependencies\s*\{[^{}]*\}"""), "")
                "app-tv" -> written.replace("    implementation(project(\":sync-client\"))", "")
                else -> written
            }
            assertTrue(module, listOf(":sync-client", ":spec-store", ":server").none { "\"$it\"" in build })
        }
        // Whatever the builds say, these tests have all that the app is made of.
        assertTrue(runCatching { Class.forName("io.github.zimbrel.qorvel.server.ServerConfig") }.isFailure)
        Class.forName("io.github.zimbrel.qorvel.syncclient.HttpSyncStore")
        assertTrue("\":core\"" in File(modules, "sync-client/build.gradle.kts").readText())
        val talking = Regex("""qorvel\.(syncclient|spec)\b|\b(SyncEngine|JournalStorage|HttpClient)\b""")
        assertEquals(listOf("HouseholdExchange.kt"), sources.filter { it.path.startsWith(root.path) && talking.containsMatchIn(it.readText()) }.map { it.name })
    }

    /** The exchange lives as long as whoever calls it: it has no scope of its own, and Android has nothing to wake up. */
    @Test
    fun theExchangeHasNothingThatRunsByItself() {
        val modules = File(root, "../..")
        val exchange = listOf("core/src/commonMain/kotlin/io/github/zimbrel/qorvel/core/sync", "sync-client/src/main").flatMap { path ->
            File(modules, path).walkTopDown().filter { it.extension == "kt" }.toList()
        }
        assertTrue(exchange.any { it.name == "SyncEngine.kt" } && exchange.any { it.name == "HttpJournalStorage.kt" })
        val alone = Regex("""GlobalScope|[^\w.]CoroutineScope\(|SupervisorJob|\bTimer\b|\bthread\s*[({]|\bThread\(|androidx\.work|android\.app|launchIn""")
        assertEquals(emptyList<String>(), exchange.filter { alone.containsMatchIn(it.readText()) }.map { it.name })
        // What outlives a cancellation is the merge that is being written, which asks nothing of any storage.
        val lasting = exchange.filter { "NonCancellable" in it.readText() }
        assertEquals(listOf("RecordReceiver.kt"), lasting.map { it.name })
        assertTrue("JournalStorage" !in lasting.single().readText())
        val manifest = sources.filter { it.name == "AndroidManifest.xml" }.joinToString { it.readText() }
        assertTrue(!Regex("(?i)sync|journal|vault").containsMatchIn(manifest.replace(Regex("(?i)qorvel"), "")))
    }
}
