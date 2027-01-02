package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.SOURCES_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceField
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.MAC
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import io.github.zimbrel.qorvel.tv.sources.tag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.hours

/** The sources and the guides managed with the remote alone, over the whole app. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class SourcesAppTest : ProfilesAppTest() {

    private fun openSources() {
        openSettings("Profils et sources")
        press(Remote.RIGHT)
        downTo("Sources et guides")
        press(Remote.OK)
    }

    private fun has(matcher: SemanticsMatcher) = compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun awaitShown(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), TIMEOUT_MS)

    private fun assertNone(vararg texts: String) = texts.forEach { assertFalse(it, has(hasText(it, substring = true))) }

    private fun goTo(line: String) {
        repeat(2) { if (!has(isFocused() and inFront() and hasText(line, substring = true))) runCatching { downTo(line) } }
        downTo(line)
    }

    private fun sources() = runBlocking { graph.sources.await().all() }

    private fun kept() = runBlocking { graph.guides.await().all() }

    private fun linked(id: String = source) = runBlocking { graph.guides.await().guidesOf(id).map { it.guideId } }

    /** A list that announces a guide, which comes with it. */
    private fun showList(channels: Int = 2, answersGuide: Boolean = true) {
        serveList(channels)
        if (answersGuide) app.answer("/guide.xml", "<tv><channel id=\"a\"/></tv>")
        runBlocking {
            val entry = SourceEntry.M3u(app.address("/list.m3u?token=$TOKEN")).resolve()
            source = graph.sources.await().add("Liste", entry.addresses.single(), entry.secrets).also { graph.importer.await().import(it) }
        }
        show()
        awaitCursor("Fictive 1")
        compose.waitUntil(TIMEOUT_MS) { linked().size == 1 }
    }

    /** [showList] with the answer to the guide left to the test. */
    private fun showListKeepingGuide() = showList(answersGuide = false)

    /** Names the channel database does not know: it would put many of them under the country of a real channel. */
    private fun serveList(channels: Int) = app.answer(
        "/list.m3u",
        "#EXTM3U url-tvg=\"${app.address("/guide.xml?token=$TOKEN")}\"\n" +
            (1..channels).joinToString("") { "#EXTINF:-1 tvg-id=\"$it\" group-title=\"News\",Fictive $it\nhttp://stream.invalid/$it\n" },
    )

    /** Asked for and ended, from the first line of the source that shows. */
    private fun refresh() {
        app.routes()
        goTo("Mettre à jour maintenant")
        press(Remote.OK)
        val seen = mutableListOf<String>()
        compose.waitUntil(TIMEOUT_MS) { seen += app.routes(); "/list.m3u" in seen }
        compose.waitUntil(TIMEOUT_MS) { !has(hasText("En cours…")) }
    }

    @Test
    fun aSourceIsRefreshedNamedAndSetWithoutShowingItsCredentials() {
        graph = app.start()
        showPortal()
        openSources()
        awaitFocus("Portal")
        awaitShown("2 chaînes")
        awaitShown("Dernière mise à jour")
        assertNone(MAC, "/portal.php", app.server.port.toString())
        press(Remote.RIGHT)
        goTo("Mise à jour, app ouverte")
        press(Remote.OK, Remote.UP, Remote.OK)
        awaitShown("Toutes les 12 heures")
        goTo("Renommer")
        press(Remote.OK)
        type("Salon")
        awaitFocus("Renommer")
        compose.waitUntil(TIMEOUT_MS) { sources().single().name == "Salon" }
        awaitShown("Salon")
        assertEquals(12.hours.inWholeMilliseconds, sources().single().refresh_interval_ms)
        back()
        awaitFocus("Sources et guides")
        leaveSettings("Profils et sources")
    }

    /** The user took it off: only the user brings it back. */
    @Test
    fun aGuideTakenOffComesBackOnlyWhenItIsAdded() {
        graph = app.start()
        showList()
        openSources()
        awaitFocus("Liste")
        press(Remote.DOWN)
        awaitShown("Annoncé par «\u00A0Liste\u00A0»")
        press(Remote.RIGHT)
        goTo("Supprimer le guide")
        press(Remote.OK, Remote.DOWN, Remote.OK)
        awaitFocus("Liste")
        assertEquals(emptyList<String>(), linked())

        press(Remote.RIGHT)
        serveList(3)
        refresh()
        awaitShown("3 chaînes")
        assertEquals(0, kept().size)

        goTo("Guides liés")
        press(Remote.OK)
        awaitShown("Annoncé par la source")
        assertNone(TOKEN)
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { linked().size == 1 }
        awaitShown("Lié")
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { linked().isEmpty() }
        compose.waitUntil(TIMEOUT_MS) { !has(hasText("Lié")) }
        assertEquals(1, kept().size)
        press(Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { linked().size == 1 }
        // Still the one its source announces: it follows its credentials.
        assertEquals(GuideOrigin.ANNOUNCED, runBlocking { graph.guides.await().guidesOf(source).single().origin })
    }

    /** Only their host is told of them, without its port. */
    @Test
    fun aGuideOfTheUserIsAddedThenGivenAnotherAddress() {
        graph = app.start()
        showPortal()
        app.answer("/own.xml", "<tv><channel id=\"a\"/></tv>")
        app.answer("/new.xml", "<tv><channel id=\"a\"/></tv>")
        openSources()
        awaitFocus("Portal")
        downTo("Ajouter un guide")
        press(Remote.OK)
        type(app.address("/own.xml?token=$TOKEN"))
        compose.waitUntil(TIMEOUT_MS) { linked().size == 1 }
        assertEquals(app.address("/own.xml?token=$TOKEN"), kept().single().url)
        compose.waitUntil(TIMEOUT_MS) { "/own.xml" in app.routes() }

        press(Remote.UP, Remote.UP)
        awaitFocus("localhost")
        press(Remote.RIGHT)
        goTo("Adresse du guide XMLTV")
        press(Remote.OK)
        awaitShown("Adresse")
        assertNone(TOKEN, app.server.port.toString())
        type(app.address("/new.xml?token=$TOKEN"))
        compose.waitUntil(TIMEOUT_MS) { kept().single().url == app.address("/new.xml?token=$TOKEN") }
        compose.waitUntil(TIMEOUT_MS) { "/new.xml" in app.routes() }
        assertNone(TOKEN, app.server.port.toString())
    }

    /** Each would be another download, and a provider may block an account for them. */
    @Test
    fun aRefreshAskedForAgainWhileItRunsIsDoneOnce() {
        graph = app.start()
        showList()
        val guide = linked().single()
        val manager = graph.sourceManager
        awaitStartImport(guide)
        assertOneDownload("/list.m3u", { manager.refreshSource(source, null) }) { graph.importer.await().import(source) }
        assertOneDownload("/guide.xml", { manager.refreshGuide(guide, null) }) { graph.guideImporter.await().import(guide) }
    }

    /**
     * The guide that showList's list announces is imported by itself, a moment after it is linked (SourceFlow.addGuides, then
     * refreshGuide), and nothing tells when. Its download is the one more that this count would meet now and then: waits for it, then for
     * the lock it holds.
     */
    private fun awaitStartImport(guide: String) = runBlocking {
        val seen = mutableListOf<String>()
        val until = System.currentTimeMillis() + TIMEOUT_MS
        while ("/guide.xml" !in seen && System.currentTimeMillis() < until) {
            seen += app.routes()
            delay(20)
        }
        assertTrue("the guide announced is downloaded by itself", "/guide.xml" in seen)
        // Behind the import of the start, which holds the same lock: it is over when this returns.
        runCatching { graph.guideImporter.await().import(guide) }
        app.routes()
    }

    /** The import of the start, held; [body] runs while it is, with the guide, and counts what is asked of the provider from the start on. */
    private fun whileTheStartImportRuns(body: suspend CoroutineScope.(guide: String, release: () -> Unit) -> Unit) = runBlocking {
        graph = app.start()
        app.routes()
        val held = CountDownLatch(1)
        val seen = AtomicInteger()
        app.answer("/guide.xml") {
            // The first one is that of the start.
            if (seen.incrementAndGet() == 1) held.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            MockResponse(code = 403)
        }
        showListKeepingGuide()
        val guide = linked().single()
        val until = System.currentTimeMillis() + TIMEOUT_MS
        while (seen.get() < 1 && System.currentTimeMillis() < until) delay(20)
        assertEquals("the import of the start is the one held", 1, seen.get())
        body(this, guide) { held.countDown() }
    }

    /** One wish of the user, one download: the import of the start is that of the guide already. The screen shows it as refreshing until it ends. */
    @Test
    fun aRefreshAskedWhileTheImportOfTheStartRunsIsNotDownloadedAgain() = whileTheStartImportRuns { guide, release ->
        repeat(3) { assertEquals(SettingEnd.DONE, graph.sourceManager.refreshGuide(guide, null).await()) }
        assertTrue(guide in graph.sourceManager.refreshing.first { it.isNotEmpty() })
        release()
        graph.sourceManager.refreshing.first { it.isEmpty() }
        assertEquals(1, app.routes().count { it == "/guide.xml" })
    }

    /** What changes meanwhile (a link, an accepted proposal) is not the same wish: import() is still downloaded after the one that runs. */
    @Test
    fun anImportOfTheScreensAskedWhileTheImportOfTheStartRunsIsDownloadedAfterIt() = whileTheStartImportRuns { guide, release ->
        val import = async(Dispatchers.IO) { runCatching { graph.guideImporter.await().import(guide) } }
        delay(500)
        release()
        assertTrue(import.await().isFailure)
        graph.sourceManager.refreshing.first { it.isEmpty() }
        assertEquals(2, app.routes().count { it == "/guide.xml" })
    }

    /** Only the guide that downloads is spared: another one is refreshed as ever. */
    @Test
    fun anotherGuideDownloadingDoesNotStopTheRefreshOfThisOne() = whileTheStartImportRuns { _, release ->
        app.answer("/other.xml", "<tv><channel id=\"b\"/></tv>")
        val other = graph.guides.await().add(app.address("/other.xml"))
        assertEquals(SettingEnd.DONE, graph.sourceManager.refreshGuide(other, null).await())
        release()
        graph.sourceManager.refreshing.first { it.isEmpty() }
        assertEquals(1, app.routes().count { it == "/other.xml" })
    }

    /** [import] waits for all that was [ask]ed for before it. */
    private fun assertOneDownload(route: String, ask: () -> Deferred<SettingEnd>, import: suspend () -> Unit) = runBlocking {
        val refreshing = graph.sourceManager.refreshing
        refreshing.first { it.isEmpty() }
        app.routes()
        val release = CountDownLatch(1)
        app.answer(route) {
            release.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            MockResponse(code = 403)
        }
        repeat(3) { assertEquals(SettingEnd.DONE, ask().await()) }
        release.countDown()
        assertTrue(runCatching { import() }.isFailure)
        refreshing.first { it.isEmpty() }
        assertEquals(route, 2, app.routes().count { it == route })
    }

    /** What becomes of the import is told there. */
    @Test
    fun theFormStaysWhileItImports() {
        graph = app.start()
        showPortal()
        compose.runOnIdle { graph.sourceFlow.edit() }
        await("Ajouter une source")
        val release = CountDownLatch(1)
        app.answer("/refused.m3u") {
            release.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            MockResponse(code = 403)
        }
        compose.onNode(hasTestTag(SourceField.LIST_URL.tag)).performTextReplacement(app.address("/refused.m3u"))
        compose.onNode(hasText("Charger")).performSemanticsAction(SemanticsActions.OnClick)
        awaitShown("Annuler")
        compose.onNode(hasText("Gérer les sources et les guides")).performSemanticsAction(SemanticsActions.OnClick)
        release.countDown()
        compose.waitUntil(TIMEOUT_MS) { !has(hasText("Annuler")) }
        assertFalse(has(hasTestTag(SOURCES_TAG)))
        compose.onNode(hasTestTag(SourceField.LIST_URL.tag)).assertExists()
    }

    /** Never over what plays: here only. */
    @Test
    fun aListThatLostMostOfItsChannelsIsSaid() {
        graph = app.start()
        showList(120)
        openSources()
        awaitFocus("Liste")
        press(Remote.RIGHT)
        serveList(40)
        refresh()
        awaitShown("La dernière liste reçue n’avait que 40 chaînes.")
        awaitShown("120 chaînes")
        awaitShown("Liste reçue incomplète")
        app.answer("/list.m3u") { MockResponse(code = 403) }
        refresh()
        awaitShown("Le serveur refuse l’accès. Vérifiez l’abonnement.")
    }

    @Test
    fun aSourceAddedTwiceIsDeletedAndTheOtherOneStays() {
        graph = app.start()
        showPortal()
        val second = runBlocking {
            val entry = SourceEntry.Stalker(app.address("/portal.php"), MAC, "").resolve()
            graph.sources.await().add("Double", entry.addresses.single(), entry.secrets).also { graph.importer.await().import(it) }
        }
        openSources()
        // The one that is shown, opened first at each start.
        awaitFocus("Portal")
        press(Remote.RIGHT)
        goTo("Supprimer la source")
        press(Remote.OK)
        awaitShown("Supprimer «\u00A0Portal\u00A0»\u00A0?")
        press(Remote.DOWN, Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { sources().map { it.id } == listOf(second) }
        awaitCursor("Delta")
        openSources()
        awaitFocus("Double")
    }

    @Test
    fun theAccountIsTypedAgainInTheFormAndGivenUpWithBack() {
        graph = app.start()
        showPortal()
        openSources()
        awaitFocus("Portal")
        press(Remote.RIGHT)
        goTo("Adresse et compte")
        press(Remote.OK)
        awaitShown("Changer l’adresse ou le compte de «\u00A0Portal\u00A0»\u00A0?")
        press(Remote.DOWN, Remote.DOWN, Remote.OK)
        await("Changer l’adresse ou le compte")
        assertNone(MAC)
        back()
        awaitCursor("Delta")

        app.servePortal("/other/portal.php")
        openSources()
        awaitFocus("Portal")
        press(Remote.RIGHT)
        goTo("Adresse et compte")
        press(Remote.OK, Remote.DOWN, Remote.DOWN, Remote.OK)
        await("Changer l’adresse ou le compte")
        compose.onNode(hasTestTag("source-field-NAME")).assertDoesNotExist()
        compose.onNode(hasTestTag(SourceField.PORTAL.tag)).performTextReplacement(app.address("/other/portal.php"))
        compose.onNode(hasTestTag(SourceField.MAC.tag)).performTextReplacement("00:1A:79:00:00:01")
        repeat(3) { press(Remote.DOWN) }
        awaitFocus("Charger")
        press(Remote.OK)
        awaitCursor("Delta")
        assertEquals(source to app.address("/other/portal.php"), sources().single().let { it.id to it.address()?.url })
    }

    @Test
    fun aChildReachesTheSourcesWithThePinAloneUntilTheAppIsLeft() {
        graph = app.start()
        showPortal()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
        openSources()
        awaitPin()
        assertFalse(has(hasTestTag(SOURCES_TAG)))
        pin(CODE)
        awaitFocus("Portal")
        press(Remote.RIGHT)
        goTo("Mise à jour, app ouverte")
        press(Remote.OK, Remote.UP, Remote.OK)
        compose.waitUntil(TIMEOUT_MS) { sources().single().refresh_interval_ms == 12.hours.inWholeMilliseconds }
        leaveAndComeBack()
        assertFalse(has(hasTestTag(SOURCES_TAG)))
        awaitFocus("Sources et guides")
        press(Remote.OK)
        awaitPin()
        pin(CODE)
        awaitFocus("Portal")
        press(Remote.RIGHT)
        goTo("Adresse et compte")
        press(Remote.OK, Remote.DOWN, Remote.OK)
        // Its PIN was given: not asked for again by the form.
        await("Ajouter une source")
        assertFalse(has(hasTestTag(PIN_FIELD_TAG)))
    }

    /** A box whose keystore fails: nothing is kept past the process. */
    @Test
    fun secretsThatAreLostAreToldAndTypedAgain() {
        graph = app.start(key = null)
        showPortal()
        close()
        graph = app.start(key = null)
        show()
        awaitShown("Cet appareil ne peut pas garder les identifiants")
        back()
        await("Ajouter une source")
        compose.onNode(hasText("Gérer les sources et les guides")).assertExists()
        repeat(3) { press(Remote.RIGHT) }
        awaitFocus("Portal")
        press(Remote.DOWN)
        awaitFocus("Gérer les sources et les guides")
        press(Remote.OK)
        awaitFocus("Portal")
        awaitShown("Cet appareil ne peut pas garder les identifiants")
        awaitShown("Identifiants à ressaisir")
        press(Remote.RIGHT, Remote.OK)
        compose.waitUntilAtLeastOneExists(hasSetTextAction() and hasTestTag(SourceField.MAC.tag), TIMEOUT_MS)
    }

    private companion object {
        const val TOKEN = "fictive-token"
    }
}
