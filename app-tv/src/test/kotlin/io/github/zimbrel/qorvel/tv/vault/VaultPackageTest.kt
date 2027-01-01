package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.tv.ui.text.HardcodedText
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The settings and the form of a first source alone lead to the vault, and only as long as it is offered, which it is; nothing exchanges with a storage otherwise. */
class VaultPackageTest {
    private val root = File(HardcodedText.SOURCE_DIR)

    /** The app, and the modules it is made of that have screens or play a stream. */
    private val roots = listOf(root, File("../ui-app/src"), File("../app-mobile/src"), File("../desktop/src"), File("../player/src"))

    /** Every source set but the tests: a flavour or a build type could open it as well. */
    private val sources = roots.flatMap { root ->
        val ofTests = Regex("^(test|\\w*Test/|\\w+Contract)", RegexOption.IGNORE_CASE)
        root.walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "java", "xml") && !ofTests.containsMatchIn(it.relativeTo(root).invariantSeparatorsPath) }
            .toList()
            .also { assertTrue(root.path, it.isNotEmpty()) }
    }

    /** That of the TV, with what it shares, and that of the phone, the tablet and the PC. */
    private fun File.isInPackage() = "/tv/vault/" in invariantSeparatorsPath || "/ui/vault/" in invariantSeparatorsPath

    private val inside get() = sources.filter { it.isInPackage() }

    /** What these open the vault by, and what the app has of its exchange, of that of its settings, of the sources that come by it, of the network it goes on, of the time that goes by, of what closes it as the app is left and of what the household has twice. */
    private val door = Regex("""import io\.github\.zimbrel\.qorvel\.tv\.vault\.(IS_VAULT_OFFERED|VaultAccess|VaultHost|deviceVault|settingExchange|householdExchange|ExchangeParts|SourceWork|StorageClient|clockGuard|recordReceiver|changeJournal|networkChanges|mayUseLocalNetwork|SinceBoot|touchBackupFolders|ClosesAsTheAppIsLeft|DeviceTwins|HouseholdTwins|TwinParts|TwinsInTheApp|TwinsNotice|rememberTwinsToTell|twinsEntry)\n|""" +
        """import io\.github\.zimbrel\.qorvel\.ui\.vault\.(DeviceHousehold|HouseholdParts|VaultPage|DeviceBackupFolders|FileBackupFolders|TwinsNotice|TwinsPage|networkChanges)\n""")

    /** What the other devices see of one: it opens nothing. */
    private val description = "import io.github.zimbrel.qorvel.core.vault.DeviceDescription\n"

    private fun File.withoutTheDoor() = readText().replace(door, "").replace(description, "")

    @Test
    fun theVaultIsOfferedByItsConstantAlone() {
        assertTrue(IS_VAULT_OFFERED)
        val through = sources.filterNot { it.isInPackage() }.filter { door.containsMatchIn(it.readText()) }.map { it.name }
        assertEquals(setOf("AppGraph.kt", "MainActivity.kt", "SettingsScreen.kt", "SettingsSource.kt", "AppData.kt", "AppRoot.kt", "MobileGraph.kt", "MobileRoot.kt", "DesktopSession.kt", "DesktopRoot.kt", "QorvelApplication.kt"), through.toSet())
        // The settings of the phone and of the PC have its line, and its page, where there is one alone.
        assertTrue("if (data.household != null) leads(Setting.VAULT, AppPage.VAULT, null)" in sources.single { it.name == "SettingEntries.kt" }.readText())
        assertTrue("AppPage.VAULT -> data.household?.let { household ->\n" in sources.single { it.name == "AppRoot.kt" }.readText())
        assertTrue("AppPage.TWINS -> data.twins?.let { " in sources.single { it.name == "AppRoot.kt" }.readText())
        // What the household has twice, there with the vault alone.
        assertTrue("val twins: HouseholdTwins? = household?.let {" in sources.single { it.name == "AppData.kt" }.readText())
        assertTrue("val householdTwins: HouseholdTwins? = heldVault?.let {" in sources.single { it.name == "AppGraph.kt" }.readText())
        // Nobody but a test says otherwise than the constant.
        assertEquals(setOf("AppGraph.kt", "MobileGraph.kt", "DesktopSession.kt"), sources.filter { "offersVault" in it.readText() }.map { it.name }.toSet())
        assertEquals(listOf("AppGraph.kt"), sources.filter { "deviceVault(" in it.readText() && !it.isInPackage() }.map { it.name })
        // The one that makes an exchange is made with the vault, and only where it is offered.
        val graph = File(root, "main/kotlin/io/github/zimbrel/qorvel/tv/AppGraph.kt").readText()
        assertTrue(Regex("""private val heldVault = if \(offersVault\) \{\s+deviceVault\([^\n]*\n\s+receiver = [^\n]*\n[^\n]*\n\s+journalOf = [^\n]*\n\s+\) \{[^\n]*\n\s+householdExchange\(""").containsMatchIn(graph))
        assertEquals(1, Regex("""\bhouseholdExchange\(""").findAll(graph).count())
        // One client for all that is asked of a storage by each data that there are, made with the same vault: those of the TV, and those of the phone or of the PC.
        assertEquals(listOf("AppData.kt", "AppGraph.kt"), sources.flatMap { file -> Regex("""(?<!class )\bStorageClient\(""").findAll(file.readText()).map { file.name }.toList() }.sorted())
        assertEquals(listOf("StorageClient.kt"), sources.filter { Regex("""\bHttp(Recovery|Paired|Host|Journal|Attachment)Storage\(|\bHttpSyncStore\(""").containsMatchIn(it.readText()) }.map { it.name })
        assertTrue(Regex("""deviceVault\([^\n]*\bStorageClient\(""").containsMatchIn(graph))
        // One journal as well: two would date and seal the same changes beside each other.
        assertEquals(1, Regex("""\bchangeJournal\(""").findAll(graph).count())
        // And one of what asks the folders of the backups, whichever interface is open.
        assertEquals(listOf("FileBackupFolders.kt", "TouchBackupFolders.kt", "VaultAccess.kt"), sources.flatMap { file -> Regex("""(?<!class )\bFolderCalls\(""").findAll(file.readText()).map { file.name }.toList() }.sorted())
        // Nor does the app of the phone or of the PC say what it is seen as, without which its data make none.
        for (name in listOf("MobileGraph.kt", "DesktopSession.kt")) {
            val text = sources.single { it.name == name }.readText()
            assertTrue(name, "offersVault: Boolean = IS_VAULT_OFFERED," in text)
            assertTrue(name, Regex("""seenInHousehold = if \(offersVault\) \{ \{ seenInHousehold\(\w*\) \} \} else null""").containsMatchIn(text))
        }
        val making = sources.flatMap { file -> file.readLines().filter { Regex("""(?<!class )\bDeviceHousehold\(""").containsMatchIn(it) }.map { file.name } }
        assertEquals(listOf("AppData.kt"), making)
        assertTrue(Regex("""val household: DeviceHousehold\? = seenInHousehold\?\.let \{""").containsMatchIn(sources.single { it.name == "AppData.kt" }.readText()))
        assertTrue(Regex("""DeviceHousehold\(\s+scope,\s+HouseholdParts\([^\n]*\n[^\n]*\n\s+StorageClient\(""").containsMatchIn(sources.single { it.name == "AppData.kt" }.readText()))
    }

    /** The usual time stands still as an Android device sleeps, and a storage that was left alone before would be for as long again. */
    @Test
    fun theSleepOfAnAndroidDeviceCountsOnBothInterfaces() {
        fun text(name: String) = sources.single { it.name == name }.readText()
        assertTrue("StorageClient(okHttp, networkChanges(appContext), SinceBoot)" in text("AppGraph.kt"))
        assertTrue("storageTime = SinceBoot," in text("QorvelApplication.kt"))
        assertTrue("storageTime = storageTime," in text("MobileGraph.kt"))
        assertFalse("storageTime" in text("DesktopSession.kt"))
    }

    /** Where Android gives the network of the home to nobody, a user who adds a device by its QR code is not kept waiting for it. */
    @Test
    fun bothInterfacesAskTheSystemForTheNetworkOfTheHome() {
        fun text(name: String) = sources.single { it.name == name }.readText()
        assertTrue("client.localNetwork { mayUseLocalNetwork(context) }" in text("VaultAccess.kt"))
        assertTrue("mayUseLocalNetwork = { mayUseLocalNetwork(this) }," in text("QorvelApplication.kt"))
        for (name in listOf("MobileGraph.kt", "AppData.kt")) assertTrue(name, "mayUseLocalNetwork = mayUseLocalNetwork," in text(name))
        assertTrue("storageClient.localNetwork(mayUseLocalNetwork)" in text("DeviceHousehold.kt"))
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
        assertEquals(setOf("AppGraph.kt: settingExchange(", "DeviceHousehold.kt: card?.let { settingExchange(parts.database(), parts.identity(), parts.records(), authorClock.await(), it(), ioDispatcher, onSettings) }", "SettingExchange.kt: fun settingExchange("), naming("settingExchange").toSet())
        assertEquals(listOf("SettingExchange.kt"), sources.filter { Regex("""(?<!class )\bAuthorClockGuard\(""").containsMatchIn(it.readText()) }.map { it.name })
        // One for each data that there are: those of the TV, and those of the phone or of the PC, which have it without a vault too.
        assertEquals(listOf("AppData.kt", "AppGraph.kt", "DeviceHousehold.kt"), sources.flatMap { file -> Regex("""(?<!fun )\bclockGuard\(""").findAll(file.readText()).map { file.name }.toList() }.sorted())
    }

    /** The screen of the vault leads to that of its storage, and nothing else does. */
    @Test
    fun theStorageIsReachedByTheVaultAlone() {
        val named = inside.flatMap { file -> file.readLines().filter { Regex("""\bStorageScreen\(""").containsMatchIn(it) }.map { file.name } }
        assertEquals(listOf("StorageScreen.kt", "VaultAccess.kt"), named.sorted())
    }

    /** So it does to that of the backups. */
    @Test
    fun theBackupsAreReachedByTheVaultAlone() {
        val named = inside.flatMap { file -> file.readLines().filter { Regex("""\bBackupScreen\(""").containsMatchIn(it) }.map { file.name } }
        assertEquals(listOf("BackupScreen.kt", "VaultAccess.kt"), named.sorted())
    }

    /** So it does to that of the devices, which are those of the storage as well. */
    @Test
    fun theDevicesAreReachedByTheVaultAlone() {
        fun naming(name: String) = sources.flatMap { file -> file.readLines().filter { Regex("(?<!class )\\b$name\\(").containsMatchIn(it) }.map { file.name } }.sorted()
        assertEquals(listOf("DevicesScreen.kt", "VaultAccess.kt"), naming("DevicesScreen"))
        assertEquals(listOf("DeviceHousehold.kt", "VaultAccess.kt"), naming("DevicesOfHousehold"))
        // On a phone and on a PC, the page of the vault alone leads to another device, and to nothing of theirs that whoever may not could change.
        assertEquals(listOf("AddDevice.kt", "VaultPage.kt"), naming("rememberDeviceAdding"))
        assertTrue("LateDevices(members::await).guarded { isAllowed() }" in sources.single { it.name == "DeviceHousehold.kt" }.readText())
    }

    /** What reaches a storage or a backup writes the vault, which an exchange under way would write over: neither can be made without the exchange to stop. */
    @Test
    fun whatWritesTheVaultIsMadeWithTheExchangeToStop() {
        // On a phone and on a PC, whoever may not is refused before the exchange is stopped.
        val made = mapOf("DeviceStorages" to ".aside(exchange)", "DeviceRestores" to ".aside(exchange)", "RestoresHere" to ".aside(exchange).guarded(isAllowed)")
        for ((name, end) in made) {
            val named = inside.flatMap { it.readLines() }.filter { Regex("\\b$name\\(").containsMatchIn(it) }
            assertEquals(name, listOf(false, true), named.map { it.endsWith(end) }.sorted())
            assertTrue(name, "private class $name(" in named)
        }
    }

    @Test
    fun nothingElseOutsideThePackageNamesTheVaultOrTheJournal() {
        assertTrue(sources.any { it.name == "SettingsScreen.kt" } && sources.any { it.name == "AndroidManifest.xml" })
        assertTrue(inside.isNotEmpty())
        val names = Regex("""qorvel\.tv\.vault\b|qorvel\.core\.(vault|sync|crypto|backup)\b|qorvel\.(syncclient|spec)\b|""" +
            """\b(VaultScreen|HouseholdVault|NewVault|ShownWords|NewVaultFlow|NewVaultPane|VaultState|ChangeJournal|SyncEngine|SyncState|JournalStorage|AuthorClockGuard|ClockSkewStore|VaultBackup|VaultRestore|AutomaticBackup|BackupFiles|BackupFolders?|BackupScreen|BackupFlow|BackupOpening|BackupPlaces?|DeviceBackups|DocumentBackupFolder|TypedWords|RestoreFlow|RestorePane|Restores|[dD]eviceRestores|FoundVault|ReadFolder|StorageScreen|StoragePane|StorageFlow|Storages|[dD]eviceStorages|VaultOnStorage|JoinByWords|JoinByShortCode|JoinByShownCode|ShownCodePane|QrToRead|ShortCodePane|ShortCodes|MetDevice)\b|Res\.string\.vault_""")
        assertEquals(emptyList<String>(), sources.filterNot { it.isInPackage() }.filter { names.containsMatchIn(it.withoutTheDoor()) }.map { it.name })
    }

    /** What Android saves of a screen is written to the storage in clear, and so are its logs. */
    @Test
    fun thePackageSavesNothingAndLogsNothing() {
        val saved = Regex("""rememberSaveable|\bSaver\b|SavedState|Bundle|android\.util\.Log|println|\.journal\b|ClipboardManager|LocalClipboard""")
        assertEquals(emptyList<String>(), inside.filter { saved.containsMatchIn(it.readText()) }.map { it.name })
    }

    /** A TV has no password manager to copy the words to: there, some of them are asked for before the vault is made. */
    @Test
    fun theWordsAreCopiedOnThePhoneAndThePcAlone() {
        val copies = Regex("""\b(prepareToCopy|CopyableWords|confirmKept|SecretClipboard|CopiedWords)\b""")
        val onTheTv = sources.filter { "app-tv/" in it.invariantSeparatorsPath || it.startsWith(root) || "/tv/vault/" in it.invariantSeparatorsPath }
        assertTrue(onTheTv.any { it.name == "AppGraph.kt" })
        assertEquals(emptyList<String>(), onTheTv.filter { copies.containsMatchIn(it.readText()) }.map { it.name })
        assertTrue(sources.any { it.name == "DeviceHousehold.kt" && copies.containsMatchIn(it.readText()) })
    }

    /** What talks to a storage is in the app of the TV and in the screens of the others, and the server in none: tests alone run it, those of the core and those that two emulators play. */
    @Test
    fun whatExchangesAloneHasTheClientOfAStorageAndNothingHasTheServer() {
        val modules = File(root, "../..")
        for (module in listOf("app-tv", "app-mobile", "ui-app", "desktop", "player", "core", "shared", "resources")) {
            val written = File(modules, "$module/build.gradle.kts").readText()
            val build = when (module) {
                "core" -> written.replace(Regex("""\bjvmTest\.dependencies\s*\{[^{}]*\}"""), "")
                "app-tv" -> written.replace("    implementation(project(\":sync-client\"))", "")
                "ui-app" -> written.replace(Regex("""\bjvmTest\.dependencies\s*\{[^{}]*\}"""), "").replace("implementation(project(\":sync-client\"))", "")
                else -> written
            }
            assertTrue(module, listOf(":sync-client", ":spec-store", ":server").none { "\"$it\"" in build })
        }
        // Whatever the builds say, these tests have all that the app is made of.
        assertTrue(runCatching { Class.forName("io.github.zimbrel.qorvel.server.ServerConfig") }.isFailure)
        Class.forName("io.github.zimbrel.qorvel.syncclient.HttpSyncStore")
        assertTrue("\":core\"" in File(modules, "sync-client/build.gradle.kts").readText())
        val talking = Regex("""qorvel\.(syncclient|spec)\b|\b(SyncEngine|JournalStorage|HttpClient)\b""")
        val apps = sources.filter { file -> !file.path.startsWith(File("../player/src").path) }
        assertEquals(setOf("HouseholdExchange.kt", "DeviceHousehold.kt", "StorageClient.kt"), apps.filter { talking.containsMatchIn(it.readText()) }.map { it.name }.toSet())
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
