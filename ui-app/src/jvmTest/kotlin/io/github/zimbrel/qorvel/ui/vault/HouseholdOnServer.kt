package io.github.zimbrel.qorvel.ui.vault

import io.github.zimbrel.qorvel.core.settings.DeviceCard
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.server.RunningServer
import io.github.zimbrel.qorvel.server.ServerConfig
import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.startServer
import io.github.zimbrel.qorvel.ui.SecretClipboard
import io.github.zimbrel.qorvel.ui.TestAppData
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Clock
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking

/** The apps of a phone and of a PC, and the real storage they exchange through. Fictive words, code and sources only. */
internal class HouseholdOnServer : AutoCloseable {
    private val folder = Files.createTempDirectory("qorvel-household-")
    private val server: RunningServer = startServer(ServerConfig(setOf(ServerModule.Sync), port = 0, dataDirectory = folder, creationCode = CODE), host = "127.0.0.1")
    val origin = "http://127.0.0.1:${runBlocking { server.port() }}"
    private val apps = mutableListOf<TestAppData>()

    fun app(
        name: String, platform: String, inFront: MutableStateFlow<Boolean> = MutableStateFlow(true), card: DeviceCard? = null, onIdleStop: () -> Unit = {}, networkChanges: Flow<Unit> = emptyFlow(),
        clock: Clock = Clock.System, storageTime: TimeSource = TimeSource.Monotonic, clipboard: SecretClipboard? = null, screens: CoroutineScope? = null,
    ) = TestAppData(
        clock, inFront = inFront, seenInHousehold = { DeviceDescription(name, platform) }, deviceCard = card, onIdleStopFromElsewhere = onIdleStop, networkChanges = networkChanges,
        storageTime = storageTime, clipboard = clipboard, screens = screens,
    ).also { apps += it }

    /** Makes a vault on this device, puts it on the storage, and gives its 24 words. */
    suspend fun TestAppData.makeVault(): String {
        val household = checkNotNull(data.household)
        val words = checkNotNull(household.vault.await().prepare(DeviceDescription("Living room", "linux"))).use { new ->
            new.words.joinToString(" ").also { assertEquals(WordsCheck.MADE, new.confirm(new.asked.map { place -> new.words[place - 1] })) }
        }
        val storages = household.storages()
        val first = storages.connect(origin, CODE, words, null, emptySet())
        if (first is PutOutcome.DevicesToSee) assertIs<PutOutcome.Done>(storages.connect(origin, CODE, words, first.seen, emptySet()))
        else assertIs<PutOutcome.Done>(first)
        return words
    }

    /** How the exchange of each goes, and what was warned of: names alone. */
    fun said() = apps.map { app -> "${app.data.household?.exchangeState?.value} ${synchronized(app.warnings) { app.warnings.toList() }}" }

    override fun close() {
        apps.forEach { it.close() }
        server.stop()
        folder.toFile().deleteRecursively()
    }

    companion object {
        const val CODE = "the code of the tests"
    }
}
