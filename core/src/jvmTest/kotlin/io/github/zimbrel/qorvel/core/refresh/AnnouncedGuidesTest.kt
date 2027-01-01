package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.db.ChannelLimits
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.GuideStore
import io.github.zimbrel.qorvel.core.db.RecordingDriver
import io.github.zimbrel.qorvel.core.db.SourceRegistry
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.db.replaceCache
import io.github.zimbrel.qorvel.core.db.rows
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.secret.SecretVault
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The guides the sources announce, proposed, accepted and followed. Fictive values only. */
class AnnouncedGuidesTest {

    private val driver = RecordingDriver(inMemoryDriver())
    private val database = createDatabase(driver)
    private val clock = FixedClock(FIXED_INSTANT)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val sources = SourceStore(database, clock)
    private val matches = EpgMatchStore(database, io)

    /** The app's objects on one vault; another one is the app after a restart without the Keystore. */
    private inner class Session(vault: SecretVault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)) {
        val registry = SourceRegistry(sources, vault, io)
        val channels = ChannelStore(database, vault, io)
        val guides = GuideStore(database, vault, matches, clock, io)

        /** Each import asked for, with the links the guide had by then. */
        val imports = mutableListOf<Pair<String, Set<String>>>()
        var importing: () -> GuideImportResult = { DONE }
        private val arrived = mutableSetOf<String>()

        private suspend fun import(id: String): GuideImportResult {
            imports += id to guides.sourcesUsing(id).map { it.sourceId }.toSet()
            return importing().also { if (it is GuideImportResult.Imported) arrived += id }
        }

        val announced = AnnouncedGuides(
            registry, channels, guides,
            importGuide = ::import,
            importDue = { id ->
                try {
                    if (id !in arrived) import(id)
                } catch (_: NetException) {
                    // Nothing is told of a failure.
                }
            },
        )

        suspend fun addList(vararg urls: String): String =
            registry.add("List", null, SourceSecrets.M3u("http://example.invalid/list.m3u")).also { announce(it, *urls) }

        /** What an import of the list leaves. */
        suspend fun announce(sourceId: String, vararg urls: String) {
            channels.replaceCache(sourceId, guideUrls = urls.toList())
        }

        suspend fun addXtream(secrets: SourceSecrets = XTREAM) = registry.add("Panel", PANEL, secrets)

        /** Accepts everything [sourceId] announces and returns its guides, in the order they were added. */
        suspend fun acceptAll(sourceId: String): List<String> {
            announced.proposals(sourceId).forEach { announced.accept(it) }
            val linked = guides.guidesOf(sourceId).map { it.guideId }
            return guides.all().map { it.id }.filter { it in linked }
        }

        suspend fun urls() = guides.all().map { it.url }
    }

    private val session = Session()

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend Session.() -> Unit) = testScope.runTest { session.body() }

    // --- what is proposed

    @Test
    fun aListThatAnnouncesTwoGuidesProposesTwoWithoutADouble() = test {
        val source = addList(
            "http://g.invalid/1.xml?a=1&b=2",
            "relative.xml",
            "http://G.invalid:80/1.xml?b=2&a=1",
            "https://h.invalid:8443/2.xml.gz",
        )

        val proposals = announced.proposals(source)

        assertEquals(listOf("g.invalid", "h.invalid:8443"), proposals.map { it.host })
        assertTrue(proposals.all { it.sourceId == source && it.guideId == null && it.mayReplace.isEmpty() })
        assertEquals(emptyList(), guides.all(), "a proposal stores nothing")
        announced.accept(proposals.first())
        assertEquals(listOf<String?>("http://g.invalid/1.xml?a=1&b=2"), urls())
    }

    @Test
    fun anXtreamSourceProposesTheGuideOfItsAccountStoredNowhereInClear() = test {
        val source = addXtream(SourceSecrets.Xtream("fictive user", "fictive&pass/1"))

        val proposal = announced.proposals(source).single()
        assertEquals("example.invalid:8080", proposal.host)
        announced.accept(proposal)

        assertEquals(
            listOf<String?>("http://example.invalid:8080/panel/xmltv.php?username=fictive+user&password=fictive%26pass%2F1"),
            urls(),
        )
        assertEquals(emptyList(), driver.rows("SELECT * FROM source_guide"))
        val row = driver.rows("SELECT * FROM epg_source").single()
        assertTrue("example.invalid:8080" in row, "the scan reads nothing")
        row.forEach { cell -> listOf("fictive", "xmltv.php").forEach { assertFalse(it in cell.orEmpty()) } }
    }

    @Test
    fun aSourceWithoutAGuideOrWithoutItsSecretsProposesNothing() = test {
        val stalker = registry.add("Portal", PANEL, SourceSecrets.Stalker("00:1A:79:00:00:01", "FICTIVE"))
        val list = addList(GUIDE)
        val panel = addXtream()

        assertEquals(emptyList(), announced.proposals(stalker))
        assertEquals(emptyList(), announced.proposals("deleted"))
        val restarted = Session()
        assertEquals(emptyList(), restarted.announced.proposals(list))
        assertEquals(emptyList(), restarted.announced.proposals(panel))
    }

    // --- accepting

    @Test
    fun acceptingLinksTheGuideThenImportsIt() = test {
        val source = addList(GUIDE, OTHER)
        val (first, second) = announced.proposals(source)

        assertEquals(DONE, announced.accept(first))

        val guide = guides.all().single()
        assertEquals(GUIDE, guide.url)
        assertEquals(source, guide.announcedBy)
        assertEquals(listOf(GuideOrigin.ANNOUNCED), guides.guidesOf(source).map { it.origin })
        assertEquals(listOf(guide.id to setOf(source)), imports)
        assertEquals(listOf(second.host), announced.proposals(source).map { it.host }, "added already")
    }

    @Test
    fun aGuideWhoseImportFailsStaysLinked() = test {
        val source = addList(GUIDE)
        importing = { throw NetException.HttpStatus(503) }

        assertFailsWith<NetException.HttpStatus> { acceptAll(source) }

        assertEquals(1, guides.guidesOf(source).size)
        assertEquals(emptyList(), announced.proposals(source))
    }

    @Test
    fun aGuideKeptAlreadyIsLinkedToTheNextSourceAndNeverDoubled() = test {
        val first = addList(GUIDE)
        val guide = acceptAll(first).single()
        val second = addList("http://g.invalid:80/xmltv.php?password=fictive-pass&username=fictive-user")

        val proposal = announced.proposals(second).single()
        assertEquals(guide, proposal.guideId)
        announced.accept(proposal)
        announced.accept(proposal)

        assertEquals(listOf(guide), guides.all().map { it.id })
        assertEquals(setOf(first, second), guides.sourcesUsing(guide).map { it.sourceId }.toSet())
        assertEquals(guide to setOf(first, second), imports.last(), "its programmes lack those only the second source has")
    }

    @Test
    fun acceptingTwiceAddsOneGuide() = test {
        val proposal = announced.proposals(addList(GUIDE)).single()

        repeat(2) { assertEquals(DONE, announced.accept(proposal)) }

        assertEquals(1, guides.all().size)
    }

    @Test
    fun aProposalOutOfDateStoresNothing() = test {
        val deleted = addList(GUIDE)
        val changed = addList(OTHER)
        val proposals = listOf(deleted, changed).map { announced.proposals(it).single() }
        registry.delete(deleted)
        announce(changed, GUIDE)

        proposals.forEach { assertEquals(GuideImportResult.Superseded, announced.accept(it)) }

        assertEquals(emptyList(), guides.all())
        assertEquals(emptyList(), driver.rows("SELECT * FROM source_epg"))
        assertEquals(emptyList(), imports)
    }

    // --- added without asking

    @Test
    fun theGuidesOfASourceAreAddedWithoutAskingAndImported() = test {
        val source = addList(GUIDE, OTHER)

        announced.addOnce(source)

        assertEquals(listOf<String?>(GUIDE, OTHER), urls())
        assertEquals(guides.all().map { it.id to setOf(source) }, imports)
        announced.addOnce(source)
        assertEquals(2, imports.size, "they are there: nothing more to import")
    }

    @Test
    fun aGuideTheUserRemovedOrAnnouncedLaterIsNotAdded() = test {
        val source = addList(GUIDE, OTHER)
        announced.addOnce(source)
        val (unlinked, deleted) = guides.all().map { it.id }
        guides.unlink(source, unlinked)
        guides.delete(deleted)
        announce(source, GUIDE, OTHER, "http://later.invalid/a.xml")

        announced.addOnce(source)

        assertEquals(emptyList(), guides.guidesOf(source))
        assertEquals(2, imports.size)
        assertEquals(3, announced.proposals(source).size, "they stay proposed")
    }

    @Test
    fun aGuideThatMayBeOneAlreadyKeptWaitsForTheUser() = test {
        guides.add(GUIDE)
        val restarted = Session()
        val source = restarted.addList(GUIDE, OTHER)

        restarted.announced.addOnce(source)

        assertEquals(listOf<String?>(null, OTHER), restarted.urls())
        assertEquals(listOf("g.invalid"), restarted.announced.proposals(source).map { it.host })
    }

    @Test
    fun aGuideThatDidNotArriveIsAskedAgainByTheNextCallAlone() = test {
        val source = addList(GUIDE, OTHER)
        val outcomes = ArrayDeque<() -> GuideImportResult>()
        importing = { outcomes.removeFirst()() }
        outcomes += { throw NetException.HttpStatus(503) }
        outcomes += { DONE }

        announced.addOnce(source)

        val (failed, arrived) = guides.all().map { it.id }
        assertEquals(listOf(failed, arrived), imports.map { it.first }, "one failure does not stop the others")
        outcomes += { GuideImportResult.Empty }
        announced.addOnce(source)
        outcomes += { DONE }
        announced.addOnce(source)
        announced.addOnce(source)
        assertEquals(listOf(failed, arrived, failed, failed), imports.map { it.first })
    }

    /** Killed or cancelled: before the import of the guide ended, or between its link and the note of it. */
    @Test
    fun aGuideCutShortArrivesAfterARestart() = test {
        val source = addList(GUIDE)
        importing = { throw CancellationException("killed") }
        assertFailsWith<CancellationException> { announced.addOnce(source) }
        val linkedOnly = addList(OTHER)
        assertFailsWith<CancellationException> { announced.accept(announced.proposals(linkedOnly).single()) }
        imports.clear()
        importing = { DONE }

        listOf(source, linkedOnly).forEach { announced.addOnce(it) }

        assertEquals(guides.all().map { it.id }, imports.map { it.first })
    }

    @Test
    fun aGuideRemovedBeforeItArrivedIsForgotten() = test {
        val source = addList(GUIDE)
        importing = { throw NetException.HttpStatus(503) }
        announced.addOnce(source)
        guides.unlink(source, guides.all().single().id)
        importing = { DONE }

        announced.addOnce(source)

        assertEquals(1, imports.size)
        assertEquals(emptyList(), guides.guidesOf(source))
    }

    /** The app opens one source when it starts: what was cut for another arrives too. */
    @Test
    fun whatIsDueToTheOtherSourcesIsTakenUpAfterTheOneShown() = test {
        val (cut, neverShown) = addList(OTHER) to addList()
        importing = { throw NetException.HttpStatus(503) }
        announced.addOnce(cut)
        imports.clear()
        importing = { DONE }
        val channel = ReadChannel(key = "a", name = "A", stream = StreamRef.Address("http://stream.invalid/a"))
        channels.replaceCache(neverShown, channels = listOf(channel), guideUrls = listOf("http://third.invalid/a.xml"))
        val notImported = addXtream()
        val shown = addList(GUIDE)

        driver.statements.clear()
        announced.addDue(shown)

        assertTrue(driver.statements.none { "provider_group.name, channel.number" in it }, "no list is read whole to know whether it is there")
        assertEquals(listOf(shown, cut, neverShown).map(::setOf), imports.map { it.second })
        assertEquals(emptyList(), guides.guidesOf(notImported), "its first import is still to come")
    }

    /** Its list no longer decrypts: it seems to announce nothing, which must not be noted as done. */
    @Test
    fun aSourceThatCannotBeReadKeepsItsGuideForLater() = test {
        val channel = ReadChannel(key = "a", name = "A", stream = StreamRef.Address("http://stream.invalid/a"))
        val source = addList()
        channels.replaceCache(source, channels = listOf(channel), guideUrls = listOf(GUIDE))
        val restarted = Session()
        with(restarted) {
            announced.addDue(addList(OTHER))
            assertEquals(listOf<String?>(OTHER), urls())
            registry.update(source, "List", null, null, SourceSecrets.M3u("http://example.invalid/list.m3u"))
            announced.addDue(source)
            assertEquals(listOf<String?>(OTHER), urls(), "its list is still to be imported again")
            channels.replaceCache(source, channels = listOf(channel), guideUrls = listOf(GUIDE))

            announced.addDue(source)

            assertEquals(listOf<String?>(OTHER, GUIDE), urls())
        }
    }

    @Test
    fun aSourceDeletedWhileItsGuideIsImportedLeavesNothing() = test {
        val source = addList(GUIDE)
        importing = { sources.delete(source); GuideImportResult.Superseded }

        announced.addOnce(source)

        assertEquals(1, imports.size)
        listOf("epg_source", "source_epg", "device_setting").forEach { assertEquals(emptyList(), driver.rows("SELECT * FROM $it"), it) }
    }

    @Test
    fun nothingStaysNotedOfADeletedSource() = test {
        val source = addList(GUIDE)
        announced.addOnce(source)
        val noted = driver.rows("SELECT * FROM device_setting")
        assertEquals(1, noted.size)
        noted.single().forEach { cell -> listOf("fictive", "g.invalid").forEach { assertFalse(it in cell.orEmpty()) } }

        registry.delete(source)
        announced.addOnce(source)

        assertEquals(emptyList(), driver.rows("SELECT * FROM device_setting"))
    }

    // --- following the source

    @Test
    fun theGuideOfAnXtreamAccountFollowsItsCredentialsAndItsAddress() = test {
        val source = addXtream()
        val guide = acceptAll(source).single()
        guides.update(guide, offsetMinutes = 60, refreshIntervalMs = HOUR_MS)
        registry.update(source, "Panel", SourceAddress("moved.invalid", "https"), null, SourceSecrets.Xtream("new-user", "new-pass"))

        announced.follow(source)

        val followed = guides.all().single()
        assertEquals("https://moved.invalid/xmltv.php?username=new-user&password=new-pass", followed.url)
        assertEquals(listOf<Any?>(guide, "moved.invalid", 60, HOUR_MS), listOf(followed.id, followed.host, followed.offsetMinutes, followed.refreshIntervalMs))
        assertEquals(source, followed.announcedBy)
        assertEquals(listOf(guide), guides.guidesOf(source).map { it.guideId })
        assertEquals(emptyList(), announced.proposals(source))
    }

    @Test
    fun theGuidesOfAListFollowTheirNewCredentialsEachItsOwn() = test {
        val source = addList("http://g.invalid/a.xml?token=1", "http://g.invalid/b.xml?token=1")
        val (a, b) = acceptAll(source)
        announce(source, "https://g.invalid/b.xml?token=2", "http://g.invalid/a.xml?token=2", "http://g.invalid/c.xml?token=2")

        announced.follow(source)

        assertEquals("http://g.invalid/a.xml?token=2", guides.get(a)?.url)
        assertEquals("https://g.invalid/b.xml?token=2", guides.get(b)?.url)
        assertEquals(1, announced.proposals(source).size, "the third one is new")
    }

    /** Either may be the one: guessing would give it the programmes of the other. */
    @Test
    fun twoGuidesThatFitOneAddressAreBothLeft() = test {
        val before = arrayOf("http://g.invalid/a.xml?region=1", "http://g.invalid/a.xml?region=2")
        val source = addList(*before)
        val both = acceptAll(source)
        announce(source, "http://g.invalid/a.xml?region=3")

        announced.follow(source)

        assertEquals(before.toList<String?>(), urls())
        assertEquals(both, announced.proposals(source).single().mayReplace)
    }

    @Test
    fun aGuideThatCannotBeTracedIsLeftAndNamedByTheProposal() = test {
        val source = addList("http://g.invalid/fictive-pass-1/guide.xml")
        val guide = acceptAll(source).single()
        announce(source, "http://g.invalid/fictive-pass-2/guide.xml", "http://elsewhere.invalid/guide.xml")

        announced.follow(source)

        assertEquals("http://g.invalid/fictive-pass-1/guide.xml", guides.get(guide)?.url)
        assertEquals(listOf(listOf(guide), emptyList()), announced.proposals(source).map { it.mayReplace })
    }

    @Test
    fun theOnlyUnreadableGuideOfItsHostIsGivenItsAddressAgain() = test {
        val source = addList(GUIDE, "http://h.invalid/other.xml")
        val guide = acceptAll(source).first()
        val restarted = Session()
        restarted.announce(source, GUIDE)
        assertNull(restarted.guides.get(guide)?.url)

        restarted.announced.follow(source)

        assertEquals(GUIDE, restarted.guides.get(guide)?.url)
        assertEquals(source, restarted.guides.get(guide)?.announcedBy)
    }

    @Test
    fun twoUnreadableGuidesOfAHostAreAskedAboutRatherThanGuessedOrDoubled() = test {
        val source = addList("http://g.invalid/a.xml", "http://g.invalid/b.xml")
        val (a, b) = acceptAll(source)
        guides.update(a, offsetMinutes = 60, refreshIntervalMs = HOUR_MS)
        val restarted = Session()
        with(restarted) {
            registry.update(source, "List", null, null, SourceSecrets.M3u("http://example.invalid/list.m3u"))
            announce(source, "http://g.invalid/b.xml", "http://g.invalid/a.xml")

            announced.follow(source)
            assertEquals(listOf<String?>(null, null), urls())
            val proposals = announced.proposals(source)
            assertEquals(List(2) { setOf(a, b) }, proposals.map { it.mayReplace.toSet() })
            val proposal = proposals.last()
            assertEquals(DONE, announced.accept(proposal, instead = a))

            assertEquals("http://g.invalid/a.xml" to 60, guides.get(a)?.let { it.url to it.offsetMinutes })
            assertEquals(setOf(a, b), guides.all().map { it.id }.toSet())
            announced.follow(source)
            assertEquals("http://g.invalid/b.xml", guides.get(b)?.url, "the last one left is no longer in doubt")
            assertFailsWith<IllegalArgumentException> { announced.accept(proposal, instead = "another guide") }
        }
    }

    /** The host alone links a guide typed by hand, or whose host is unknown, to what is announced. */
    @Test
    fun anUnreadableGuideOfTheUserIsNamedAndNeverChanged() = test {
        val typed = guides.add(GUIDE)
        val hostless = guides.add("http://fictive-user:fictive-pass@g.invalid/a.xml")
        guides.add("http://elsewhere.invalid/a.xml")
        val restarted = Session()
        val source = restarted.addList(GUIDE)

        restarted.announced.follow(source)

        assertEquals(listOf<String?>(null, null, null), restarted.urls())
        val proposal = restarted.announced.proposals(source).single()
        assertEquals(listOf(typed, hostless), proposal.mayReplace)
        restarted.announced.accept(proposal, instead = typed)
        assertEquals(GUIDE, restarted.guides.get(typed)?.url)
        assertNull(restarted.guides.get(typed)?.announcedBy, "it stays the user's")
    }

    @Test
    fun anAddressTheUserTypedOrAnotherSourceStillAnnouncesIsKept() = test {
        val typed = guides.add("http://g.invalid/a.xml?token=1")
        val source = addList("http://g.invalid/a.xml?token=1")
        acceptAll(source)
        announce(source, "http://g.invalid/a.xml?token=2")
        announced.follow(source)
        assertEquals("http://g.invalid/a.xml?token=1", guides.get(typed)?.url)

        val (first, second) = addXtream() to addXtream()
        val shared = acceptAll(first).single()
        acceptAll(second)
        registry.update(first, "Panel", PANEL, null, SourceSecrets.Xtream("new-user", "new-pass"))
        announced.follow(first)
        assertEquals(XTREAM_GUIDE, guides.get(shared)?.url)
        registry.update(second, "Panel", PANEL, null, SourceSecrets.Xtream("new-user", "new-pass"))
        announced.follow(second)
        assertTrue(guides.get(shared)?.url.orEmpty().endsWith("username=new-user&password=new-pass"))
    }

    @Test
    fun aSharedGuideFollowsTheSourceLeftWhenItsAnnouncerIsDeleted() = test {
        val (first, second) = addXtream() to addXtream()
        val shared = acceptAll(first).single()
        acceptAll(second)
        registry.delete(first)
        registry.update(second, "Panel", PANEL, null, SourceSecrets.Xtream("new-user", "new-pass"))

        announced.follow(second)

        assertTrue(guides.get(shared)?.url.orEmpty().endsWith("username=new-user&password=new-pass"))
        assertEquals(emptyList(), announced.proposals(second))
    }

    /** The user chose the guide, not to follow the source: even one that came from another source, now announced here too. */
    @Test
    fun aGuideLinkedByHandStaysSoAndNeverFollowsTheSourceThatAnnouncesIt() = test {
        val (first, second) = addXtream() to addXtream()
        val shared = acceptAll(first).single()
        guides.link(second, shared, GuideOrigin.MANUAL)

        announced.follow(second)
        assertEquals(GuideOrigin.MANUAL, guides.guidesOf(second).single().origin)

        registry.delete(first)
        registry.update(second, "Panel", PANEL, null, SourceSecrets.Xtream("new-user", "new-pass"))
        announced.follow(second)

        assertEquals(XTREAM_GUIDE, guides.get(shared)?.url)
        assertEquals(shared to GuideOrigin.MANUAL, guides.guidesOf(second).single().let { it.guideId to it.origin })
    }

    @Test
    fun nothingPrintsAnAddress() = test {
        val source = addList(GUIDE, "http://g.invalid/fictive/" + "a".repeat(ChannelLimits.MAX_ADDRESS_LENGTH))
        val (proposal, tooLong) = announced.proposals(source)
        val printed = listOf(
            proposal.toString(),
            proposal.address.toString(),
            assertFailsWith<IllegalArgumentException> { announced.accept(proposal, instead = "no guide") }.toString(),
            assertFailsWith<IllegalArgumentException> { announced.accept(tooLong) }.toString(),
        )
        printed.forEach { text -> listOf("fictive", "xmltv", "g.invalid").forEach { assertFalse(it in text, it) } }
    }

    private companion object {
        const val HOUR_MS = 3_600_000L
        const val GUIDE = "http://g.invalid/xmltv.php?username=fictive-user&password=fictive-pass"
        const val OTHER = "http://h.invalid/other.xml"
        const val XTREAM_GUIDE = "http://example.invalid:8080/panel/xmltv.php?username=fictive-user&password=fictive-pass"
        val PANEL = SourceAddress("example.invalid:8080", basePath = "/panel")
        val XTREAM = SourceSecrets.Xtream("fictive-user", "fictive-pass")
        val DONE = GuideImportResult.Imported(channels = 1, programmes = 1, skipped = 0)
    }
}
