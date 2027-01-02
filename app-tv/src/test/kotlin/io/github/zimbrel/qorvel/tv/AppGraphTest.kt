package io.github.zimbrel.qorvel.tv

import android.app.ActivityManager
import android.content.Context
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteFullException
import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.device.RenderLevelPolicy
import io.github.zimbrel.qorvel.core.device.RenderLevelStore
import io.github.zimbrel.qorvel.core.epg.ShortGuides
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.DEFAULT_PROFILE_NAME
import io.github.zimbrel.qorvel.core.profile.ProfileStore
import io.github.zimbrel.qorvel.core.refresh.GuideImportResult
import io.github.zimbrel.qorvel.core.refresh.ImportResult
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.imageResponse
import io.github.zimbrel.qorvel.tv.logo.png
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.CountingDispatcher
import io.github.zimbrel.qorvel.tv.update.UpdateState
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readByteArray
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class AppGraphTest {

    private val context: Context = SecondGraphContext()
    private val server = MockWebServer()
    private val graphs = mutableListOf<AppGraph>()
    private val io = CountingDispatcher(Dispatchers.IO)

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() {
        graphs.forEach { it.close() }
        server.close()
        io.awaitIdle()
    }

    private fun graph(
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = io,
        openDriver: (DriverFactory) -> SqlDriver = DriverFactory::createDriver,
    ) = AppGraph(
        context,
        dispatcher,
        Clock.System,
        Instant.fromEpochSeconds(BUILD_TIME),
        databaseName = DB_NAME,
        openDriver = openDriver,
        refreshTasks = { _, _ -> NoRefreshTasks },
    ).also(graphs::add)

    @Test
    fun ktorSharesTheConnectionPoolOfTheSingleOkHttp() = runBlocking {
        val graph = graph()
        assertSame(graph.okHttp, graph.okHttp)
        server.enqueue(MockResponse(body = "ok"))
        assertEquals(0, graph.okHttp.connectionPool.connectionCount())
        graph.net.get(server.url("/a").toString()) { it.readRemaining().readByteArray() }
        assertEquals(1, graph.okHttp.connectionPool.connectionCount())
    }

    @Test
    fun closingTheNetClientLeavesTheSharedOkHttpOpen() = runBlocking {
        val graph = graph()
        server.enqueue(MockResponse(body = "ok"))
        graph.net.get(server.url("/a").toString()) { it.readRemaining().readByteArray() }
        graph.net.close()
        server.enqueue(MockResponse(body = "still"))
        graph.okHttp.newCall(Request(server.url("/b"))).execute().use { response ->
            assertEquals(200, response.code)
        }
    }

    @Test
    fun defaultUserAgentCarriesThePackageVersion() = runBlocking {
        val graph = graph()
        val versionName = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        assertEquals("QorveL/$versionName", graph.net.defaultUserAgent)
        server.enqueue(MockResponse(body = "ok"))
        graph.net.get(server.url("/a").toString()) { it.readRemaining().readByteArray() }
        assertEquals("QorveL/$versionName", server.takeRequest().headers["User-Agent"])
    }

    @Test
    fun databaseOpensOnTheIoDispatcherWithOneDefaultProfile() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val graph = graph(io)
        graph.start()
        assertFalse("no query before the I/O dispatcher runs", context.getDatabasePath(DB_NAME).exists())
        advanceUntilIdle()
        val profiles = graph.database.await().profileQueries.selectAll().executeAsList()
        assertEquals(listOf(DEFAULT_PROFILE_NAME), profiles.map { it.name })

        val again = graph(io)
        again.start()
        advanceUntilIdle()
        assertEquals(1, again.database.await().profileQueries.selectAll().executeAsList().size)
    }

    /** A failed read of the guide shows nothing, then is tried again: the channel plays meanwhile. */
    @Test
    fun aGuideThatCannotBeReadIsReadAgainLater() = runTest {
        var openings = 0
        val graph = graph(openDriver = { if (openings++ == 0) throw IllegalStateException("fictive") else it.createDriver() })
        val short = ShortGuides(this, Clock.System) { throw AssertionError("no provider is asked when the database fails") }
        assertEquals(listOf(OnAir.NOTHING, OnAir.NOTHING), graph.onAir(short, Channel("source", "channel"), "fr").take(2).toList())
        assertEquals(2, openings)
    }

    @Test
    fun theChosenLanguageIsThatOfTheNextLaunch() = runBlocking {
        val first = graph()
        first.database.await()
        assertNull("the system's language at first", first.language.tag.value)
        first.chooseLanguage("de").await()
        assertEquals("de", first.language.tag.value)

        val next = graph()
        next.database.await()
        assertEquals("de", next.language.tag.value)
        next.chooseLanguage(null).await()
        assertNull(next.language.tag.value)
    }

    @Test
    fun theLanguageIsReadByTheOpeningThatSucceeds() = runBlocking {
        graph().chooseLanguage("nl").await()
        var failures = 1
        val graph = graph(openDriver = { if (failures-- > 0) throw SQLiteDiskIOException("fictive") else it.createDriver() })
        assertTrue(runCatching { graph.database.await() }.isFailure)
        assertNull(graph.language.tag.value)

        graph.database.await()

        assertEquals("nl", graph.language.tag.value)
    }

    /** The logos of a channel list go through the single OkHttp, within the level stored for the device. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theLogosFollowTheLevelOfTheDeviceOnTheSharedOkHttp() = runBlocking {
        val graph = graph()
        val levels = RenderLevelStore(DeviceSettingStore(graph.database.await(), Clock.System), Dispatchers.IO)
        levels.saveMeasuredLevel(RenderLevel.LIGHT)
        server.enqueue(imageResponse(png(300)))
        val logo = checkNotNull(Logo.of(server.url("/logo.png").toString()))

        assertEquals(96, graph.logos().load(logo, 300)?.width)
        assertEquals(1, graph.okHttp.connectionPool.connectionCount())
        assertEquals(graph.net.defaultUserAgent, server.takeRequest().headers["User-Agent"])

        levels.saveMeasuredLevel(RenderLevel.RICH)
        assertEquals(256, graph.logos().load(logo, 300)?.width)
        assertEquals("read from the disk", 1, server.requestCount)
    }

    private fun setMemory(totalMem: Long) {
        val activityManager = context.getSystemService(ActivityManager::class.java)
        shadowOf(activityManager).setMemoryInfo(ActivityManager.MemoryInfo().apply { this.totalMem = totalMem })
    }

    @Test
    fun theHardwareProbeReadsTheAndroidSources() = runBlocking {
        setMemory(TOTAL_MEMORY)

        assertEquals(TOTAL_MEMORY, graph().hardwareProbe.measure().totalMemoryBytes)
    }

    @Test
    fun theBenchResultStoresTheLevelChosenFromTheReading() = runBlocking {
        setMemory(TOTAL_MEMORY)
        val graph = graph()
        graph.start()
        assertTrue(graph.renderLevels.await().benchDue())

        graph.recordBench(0.0).join()

        val stored = DeviceSettingStore(graph.database.await(), Clock.System).get(RenderLevelStore.LEVEL_KEY)
        val chosen = RenderLevelPolicy.choose(graph.hardwareProbe.measure())
        assertEquals(chosen.code, stored)
        assertEquals(RenderLevel.STANDARD, chosen)
        assertFalse(graph.renderLevels.await().benchDue())
    }

    @Test
    fun aDatabaseThatCannotOpenSkipsTheBenchInsteadOfCrashingTheApp() = runBlocking {
        // A folder in the place of the file: SQLite cannot open it.
        context.getDatabasePath(DB_NAME).mkdirs()
        val graph = graph()
        graph.start()

        val due = graph.benchDue()
        val record = graph.recordBench(0.0)
        record.join()

        assertFalse("no bench without a place to store its result", due)
        assertFalse("the failure reached the scope, hence the app's crash handler", record.isCancelled)
    }

    @Test
    fun theUpdateCheckRunsOnTheIoDispatcher() = runTest {
        val graph = graph(StandardTestDispatcher(testScheduler))

        checkNotNull(graph.updates).opened()

        // Its first need is the channel of the device, in the database.
        assertFalse("no query before the I/O dispatcher runs", context.getDatabasePath(DB_NAME).exists())
    }

    @Test
    fun aDatabaseThatCannotOpenSkipsTheUpdateCheckInsteadOfCrashingTheApp() = runTest {
        context.getDatabasePath(DB_NAME).mkdirs()
        val graph = graph(StandardTestDispatcher(testScheduler))

        val updates = checkNotNull(graph.updates)
        updates.opened()
        advanceUntilIdle()

        assertEquals(UpdateState.Idle, updates.state.value)
    }

    @Test
    fun theImporterWorksOnTheSourcesAndTheCacheOfTheGraph() = runBlocking {
        val graph = graph()
        graph.start()
        server.enqueue(MockResponse(body = "#EXTM3U\n#EXTINF:-1 group-title=\"News\",Fictive\nhttp://s.invalid/1\n"))
        val id = graph.sources.await().add("List", null, SourceSecrets.M3u(server.url("/list.m3u").toString()))

        assertEquals(ImportResult.Imported(channels = 1, skipped = 0), graph.importer.await().import(id))

        assertEquals(listOf("News"), graph.channels.await().groups(id).map { it.name })
    }

    /** Every store of the graph shares one matching: the guide, its link and the import of the source. */
    @Test
    fun aGuideImportedByTheGraphGivesTheChannelsTheirProgrammes() = runBlocking {
        val graph = graph()
        graph.start()
        server.enqueue(MockResponse(body = "#EXTM3U\n#EXTINF:-1 tvg-id=\"one.fr\",One\nhttp://s.invalid/1\n"))
        val source = graph.sources.await().add("List", null, SourceSecrets.M3u(server.url("/list.m3u").toString()))
        graph.importer.await().import(source)
        val start = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC).format(java.time.Instant.now())
        server.enqueue(
            MockResponse(
                body = "<tv><channel id=\"one.fr\"><display-name>One</display-name></channel>" +
                    "<programme channel=\"one.fr\" start=\"$start\"><title>News</title></programme></tv>",
            ),
        )
        val guide = graph.guides.await().add(server.url("/guide.xml").toString())
        graph.guides.await().link(source, guide, GuideOrigin.MANUAL)

        assertEquals(GuideImportResult.Imported(channels = 1, programmes = 1, skipped = 0), graph.guideImporter.await().import(guide))

        assertEquals(listOf("one.fr"), graph.guideMatches.await().matches(source).values.map { it.xmltvId })
    }

    /** A line whose own channel has no guide shows that of its other quality, on the rows as in the grid, though it is matched while they show. */
    @Test
    fun aLineShowsTheGuideOfItsOtherQualityAsSoonAsItIsMatched() = runBlocking<Unit> {
        val graph = graph()
        graph.start()
        server.enqueue(MockResponse(body = "#EXTM3U\n#EXTINF:-1,|FR| Hexa FHD\nhttp://s.invalid/1\n#EXTINF:-1 tvg-id=\"one.fr\",|FR| Hexa HD\nhttp://s.invalid/2\n"))
        val source = graph.sources.await().add("List", null, SourceSecrets.M3u(server.url("/list.m3u").toString()))
        graph.importer.await().import(source)
        val following = launch(Dispatchers.Default) { graph.channelLists().collect {} }
        val line = withTimeout(20.seconds) { graph.channelLists().filterNotNull().first { it.isCurrent && it.channels.size == 1 && it.channels.values.single().variants.size == 2 } }.channels.keys.single()
        val now = Clock.System.now()
        val short = ShortGuides(this, Clock.System) { emptyList() }
        val onAir = async(Dispatchers.Default) { graph.onAir(short, line, "fr").first { it.current != null } }
        val window = GuideWindow(listOf(line), now - 1.hours, now + 2.hours)
        val rows = async(Dispatchers.Default) { graph.guideWindows(flowOf(window), "fr").first { it.rows.single().isNotEmpty() } }
        delay(500)

        val start = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC).format(java.time.Instant.now().minusSeconds(60))
        server.enqueue(
            MockResponse(
                body = "<tv><channel id=\"one.fr\"><display-name>Unlike</display-name></channel>" +
                    "<programme channel=\"one.fr\" start=\"$start\"><title>News</title></programme></tv>",
            ),
        )
        val guide = graph.guides.await().add(server.url("/guide.xml").toString())
        graph.guides.await().link(source, guide, GuideOrigin.MANUAL)
        assertEquals(GuideImportResult.Imported(channels = 1, programmes = 1, skipped = 0), graph.guideImporter.await().import(guide))
        assertEquals("the other quality alone", 1, graph.guideMatches.await().matches(source).size)

        val shown = withTimeoutOrNull(15.seconds) { onAir.await().current?.title }
        val inGrid = withTimeoutOrNull(15.seconds) { rows.await() }
        listOf(following, onAir, rows).forEach { it.cancel() }
        assertEquals("News" to "News", shown to inGrid?.rows?.single()?.single()?.title)
        assertEquals(window, inGrid?.window)
    }

    /** The guide a list announces, accepted: added, linked and imported by the graph. */
    @Test
    fun aGuideAcceptedFromTheListIsImported() = runBlocking {
        val graph = graph()
        server.enqueue(MockResponse(body = "#EXTM3U url-tvg=\"${server.url("/guide.xml")}\"\n#EXTINF:-1 tvg-id=\"one.fr\",One\nhttp://s.invalid/1\n"))
        val source = graph.sources.await().add("List", null, SourceSecrets.M3u(server.url("/list.m3u").toString()))
        graph.importer.await().import(source)
        server.enqueue(MockResponse(body = "<tv><channel id=\"one.fr\"/><programme channel=\"one.fr\" start=\"20200101000000\"><title>Old</title></programme></tv>"))
        val announced = graph.announcedGuides.await()

        val result = announced.accept(announced.proposals(source).single())

        assertEquals(GuideImportResult.Imported(channels = 1, programmes = 0, skipped = 0), result)
        assertEquals(listOf("one.fr"), graph.guideMatches.await().matches(source).values.map { it.xmltvId })
    }

    /** Told one after the other by a screen that does not wait. */
    @Test
    fun whatIsWatchedIsKeptForTheNextLaunchInItsOrder() = runBlocking<Unit> {
        val graph = graph().apply { start() }
        val source = graph.sources.await().add("List", null, SourceSecrets.M3u("http://example.invalid/list.m3u"))
        val (a, b) = Channel(source, "a") to Channel(source, "b")
        val profile = graph.profile.filterNotNull().first().id
        listOf(a to 5.seconds, b to 5.seconds, a to 1.seconds).map { (channel, time) -> graph.watched(profile, channel, time) }.joinAll()
        assertEquals(listOf(a, b), graph.latestWatched(profile).first())
        graph.close()
        assertEquals(listOf(a, b), graph().apply { start() }.latestWatched(profile).first())
    }

    /** Taken out of the recent ones, a line leaves with its qualities until it is watched again; the history, which opens the app on it, keeps it. */
    @Test
    fun aChannelTakenOutOfTheRecentOnesStaysInTheHistory() = runBlocking<Unit> {
        val graph = graph().apply { start() }
        server.enqueue(MockResponse(body = "#EXTM3U\n#EXTINF:-1,FR: Mosane HD\nhttp://s.invalid/1\n#EXTINF:-1,FR: Mosane SD\nhttp://s.invalid/2\n#EXTINF:-1,Other\nhttp://s.invalid/3\n"))
        val source = graph.sources.await().add("List", null, SourceSecrets.M3u(server.url("/list.m3u").toString()))
        graph.importer.await().import(source)
        val shown = graph.channelLists().filterNotNull().first { lists -> lists.isCurrent && lists.channels.values.any { it.variants.size == 2 } }.channels
        val (line, details) = shown.entries.single { it.value.variants.size == 2 }
        val qualities = details.variants.map { it.channel }.toSet()
        val other = shown.keys.single { it != line }
        val profile = graph.profile.filterNotNull().first().id
        listOf(other, line).forEach { graph.watched(profile, it, 10.seconds).join() }
        val removal = OrganizeGesture.RemoveFromRecent(setOf(line))
        suspend fun removed() = graph.removedFromRecent(profile).first()

        assertEquals(GestureEnd.Done, graph.organizer.write(removal).await())
        assertEquals(qualities, removed())
        assertEquals(listOf(line, other), graph.latestWatched(profile).first())
        assertEquals(GestureEnd.Done, graph.organizer.write(OrganizeGesture.Undo(removal)).await())
        assertEquals(emptySet<Channel>(), removed())

        graph.organizer.write(removal).await()
        graph.watchedAgain(profile, other).join()
        assertEquals("another one was watched", qualities, removed())
        graph.watched(profile, line, 1.seconds).join()
        assertEquals("it goes on playing", qualities, removed())
        graph.watchedAgain(profile, line).join()
        assertEquals(emptySet<Channel>(), removed())

        graph.organizer.write(removal).await()
        assertEquals(SettingEnd.DONE, graph.clearWatched(profile).await())
        assertEquals(emptySet<Channel>(), removed())
    }

    /** The channels watched last come from the history alone: the lists are neither made nor read again for them. */
    @Test
    fun watchingAChannelReadsNoListAgain() = runBlocking<Unit> {
        val graph = graph().apply { start() }
        server.enqueue(MockResponse(body = "#EXTM3U\n#EXTINF:-1,One\nhttp://s.invalid/1\n"))
        val source = graph.sources.await().add("List", null, SourceSecrets.M3u(server.url("/list.m3u").toString()))
        graph.importer.await().import(source)
        val read = AtomicInteger()
        val shown = AtomicInteger()
        val following = launch(Dispatchers.Default) {
            graph.channelLists().filterNotNull().collect { lists ->
                read.incrementAndGet()
                if (lists.channels.isNotEmpty()) shown.incrementAndGet()
            }
        }
        val one = graph.channelLists().filterNotNull().first { it.channels.isNotEmpty() }.channels.keys.single()
        val profile = graph.profile.filterNotNull().first().id
        while (shown.get() == 0) delay(10)
        // Whatever the import still had to make.
        delay(500)
        val before = read.get()

        graph.watched(profile, one, 10.seconds).join()
        graph.latestWatched(profile).first { it == listOf(one) }
        delay(500)

        assertEquals(before, read.get())
        following.cancel()
    }

    /**
     * A list stored by the version before (0.0.7): no name shown, the classification of older rules. The app started again and in front,
     * without any import nor request, shows its channels by the names without their country prefix nor their quality marks, though a
     * channel plays from the start and does not stop.
     */
    @Test
    fun aListStoredByTheVersionBeforeShowsSimplifiedNamesAtTheNextStartWhileSomethingPlays() = runBlocking<Unit> {
        var driver: SqlDriver? = null
        val before = graph(openDriver = { factory -> factory.createDriver().also { driver = it } }).apply { start() }
        server.enqueue(MockResponse(body = "#EXTM3U\n#EXTINF:-1 group-title=\"FR| SPORTS\",|FR| HEXA SPORT FHD\nhttp://s.invalid/1\n"))
        val source = before.sources.await().add("List", null, SourceSecrets.M3u(server.url("/list.m3u").toString()))
        before.importer.await().import(source)
        before.refreshLate().join()
        withTimeout(LIST_WAIT) { before.channelLists().filterNotNull().first { lists -> lists.channels.values.any { it.name == SHOWN } } }
        // As 0.0.7 left it: the column added empty by the migration, the rules of the classification older.
        driver!!.execute(null, "UPDATE channel SET shown_name = NULL", 0)
        driver!!.execute(null, "UPDATE device_setting SET value = 'rules of 0.0.7' WHERE key = 'classification_rules'", 0)
        before.close()
        graphs.remove(before)

        val after = graph()
        val playing = launch(Dispatchers.Default) { after.whilePlaying() }
        after.start()
        after.refreshLate()

        val names = withTimeoutOrNull(LIST_WAIT) {
            after.channelLists().filterNotNull().first { lists -> lists.channels.values.any { it.name == SHOWN } }
        }?.channels?.values?.map { it.name }
        val shown = names ?: after.channelLists().filterNotNull().first().channels.values.map { it.name }
        playing.cancel()
        assertEquals(listOf(SHOWN), shown)
    }

    @Test
    fun aListLeftByAKilledProcessIsDeletedAtStartup() = runBlocking {
        val orphan = File(context.cacheDir, "lists/m3u-1f.tmp").apply { parentFile!!.mkdirs(); writeText("x") }
        val graph = graph()

        graph.start()
        graph.importer.await()

        assertFalse(orphan.exists())
    }

    @Test
    fun aPauseBufferLeftByAKilledProcessIsDeletedAtStartup() = runBlocking {
        val leftover = File(context.cacheDir, "timeshift/00000000000000000003.seg").apply { parentFile!!.mkdirs(); writeText("x") }
        val graph = graph()

        graph.start()
        val folder = graph.timeshiftFolder.await()

        assertFalse(leftover.exists())
        assertEquals(File(context.cacheDir, "timeshift"), folder)
    }

    @Test
    fun aDatabaseThatCannotOpenLeavesTheImporterFailedInsteadOfCrashingTheApp() = runTest {
        context.getDatabasePath(DB_NAME).mkdirs()
        val graph = graph(StandardTestDispatcher(testScheduler))

        graph.start()
        advanceUntilIdle()

        // runTest reports an exception that reaches a crash handler; the failure is for whoever awaits.
        assertTrue(runCatching { graph.importer.await() }.isFailure)
        assertTrue(runCatching { graph.guideImporter.await() }.isFailure)
    }

    /** Everything the database holds up, opened again once there is room, without a new process. */
    @Test
    fun aGraphWhoseDatabaseDidNotOpenIsWholeAtTheNextTry() = runBlocking<Unit> {
        val folder = context.getDatabasePath(DB_NAME).apply { mkdirs() }
        val graph = graph()
        graph.start()
        val openings = with(graph) { listOf(database, vault, sources, channels, guideMatches, guides, announcedGuides, importer, guideImporter, renderLevels) }
        openings.forEach { assertTrue(runCatching { it.await() }.isFailure) }

        folder.delete()

        openings.forEach { it.await() }
        assertEquals(1, graph.database.await().profileQueries.selectAll().executeAsList().size)
        assertTrue(graph.benchDue())
    }

    @Test
    fun theDatabaseIsOpenedOnceWhateverTheNumberOfCallers() = runBlocking {
        val drivers = AtomicInteger()
        val graph = graph { factory -> drivers.incrementAndGet(); factory.createDriver() }

        graph.start()
        val databases = List(8) { async(Dispatchers.IO) { graph.sources.await(); graph.database.await() } }.awaitAll()

        assertEquals(1, databases.toSet().size)
        assertEquals(1, drivers.get())
    }

    @Test
    fun aDatabaseOpenedHalfwayIsClosedBeforeTheNextTry() = runBlocking {
        var closed = 0
        val graph = graph { factory ->
            val driver = factory.createDriver()
            // The first write of the app, the default profile, finds no room left.
            if (closed > 0) driver else object : SqlDriver by driver {
                override fun execute(
                    identifier: Int?,
                    sql: String,
                    parameters: Int,
                    binders: (app.cash.sqldelight.db.SqlPreparedStatement.() -> Unit)?,
                ) = throw SQLiteFullException()
                override fun close() { closed++; driver.close() }
            }
        }

        assertTrue(runCatching { graph.database.await() }.exceptionOrNull() is SQLiteFullException)
        assertEquals(1, closed)

        assertEquals(1, graph.database.await().profileQueries.selectAll().executeAsList().size)
    }

    /** The next change of it, from another device, is not to be missed for that. */
    @Test
    fun aProfileThatCouldNotBeReadOnceGoesOnBeingFollowed() = runBlocking {
        val here = Thread.currentThread()
        val isBusy = AtomicBoolean()
        val graph = graph { factory ->
            val driver = factory.createDriver()
            object : SqlDriver by driver {
                override fun newTransaction() =
                    if (Thread.currentThread() != here && isBusy.compareAndSet(true, false)) error("The database is busy") else driver.newTransaction()
            }
        }
        graph.deviceSettings.await()
        val profiles = ProfileStore(graph.database.await(), Clock.System)
        val profile = profiles.current().id

        isBusy.set(true)
        profiles.setColors(profile, "#102030", null)
        withTimeout(LIST_WAIT) { while (isBusy.get()) delay(10) }
        profiles.setColors(profile, "#5b7cfa", null)

        assertEquals(profile, withTimeout(LIST_WAIT) { graph.profile.filterNotNull().first { it.accent == "#5b7cfa" } }.id)
    }

    @Test
    fun aFullStorageIsToldFromTheOtherFailures() {
        val low = { 0L }
        val enough = { 1L shl 30 }
        assertTrue(isStorageFull(SQLiteFullException(), enough))
        assertTrue(isStorageFull(IllegalStateException(SQLiteFullException()), enough))
        // SQLite does not always name it: a journal that finds no room is an input or output error.
        assertTrue(isStorageFull(SQLiteDiskIOException(), low))
        assertFalse(isStorageFull(SQLiteDiskIOException(), enough))
        assertFalse(isStorageFull(IOException(), low))
    }

    private companion object {
        // 2 GiB: STANDARD on an API 37 Robolectric device with its default cores, never LIGHT.
        const val TOTAL_MEMORY = 2L * 1024 * 1024 * 1024
        const val DB_NAME = "graph-test.db"
        const val BUILD_TIME = 1_700_000_000L
        val LIST_WAIT = 20.seconds
        const val SHOWN = "Hexa Sport"
    }
}
