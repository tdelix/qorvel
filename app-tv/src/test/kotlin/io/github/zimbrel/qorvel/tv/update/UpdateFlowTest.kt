package io.github.zimbrel.qorvel.tv.update

import android.content.Intent
import io.github.zimbrel.qorvel.core.update.NotCheckedReason
import io.github.zimbrel.qorvel.core.update.UpdateCheck
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The offer at startup, the download and the installation as one state. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class UpdateFlowTest {

    private var checks = 0
    private var answer: () -> UpdateCheck = { UpdateCheck.Offer(OFFER) }
    private var beforeAnswer: suspend () -> Unit = {}
    private var files = FakeUpdateFiles(verified())
    private var installer = FakeInstaller(InstallOutcome.INSTALLED)
    private val permission = FakePermission()
    private var now = 5.days

    private fun TestScope.flow() = UpdateFlow(backgroundScope, files, installer, permission, { now }) {
        checks++
        files.calls += "check"
        beforeAnswer()
        answer()
    }

    /** The app comes back to the front after [away]. */
    private fun TestScope.back(flow: UpdateFlow, away: Duration) {
        now += away
        flow.opened()
        runCurrent()
    }

    private fun TestScope.offered(): UpdateFlow = flow().also {
        it.opened()
        runCurrent()
        files.calls.clear()
    }

    @Test
    fun oneCheckAtTheOpeningThenTheOffer() = runTest {
        val flow = flow()
        assertEquals(UpdateState.Idle, flow.state.value)
        flow.opened()
        flow.opened()
        runCurrent()
        assertEquals(1, checks)
        assertEquals(UpdateState.Offered(OFFER), flow.state.value)
        assertEquals("nothing is downloaded unasked", 0, files.downloads)
    }

    @Test
    fun aReturnToTheAppChecksAgainAnHourAfterTheLastCheck() = runTest {
        answer = { UpdateCheck.UpToDate }
        val flow = offered()
        back(flow, 59.minutes)
        assertEquals(1, checks)
        back(flow, 1.minutes)
        assertEquals(2, checks)
        back(flow, 59.minutes)
        assertEquals("counted from the last check", 2, checks)

        answer = { UpdateCheck.Offer(OFFER) }
        back(flow, 1.minutes)
        assertEquals(UpdateState.Offered(OFFER), flow.state.value)
        assertEquals("the leftovers are those of an earlier process", 1, installer.staleDropped)
    }

    @Test
    fun aCheckWithoutNetworkIsMadeAgainAtTheNextReturnAMinuteLater() = runTest {
        answer = { UpdateCheck.NotChecked(NotCheckedReason.NETWORK) }
        val flow = offered()
        back(flow, 59.seconds)
        assertEquals(1, checks)
        back(flow, 1.seconds)
        assertEquals(2, checks)
        assertEquals("the leftovers are dropped once", 1, installer.staleDropped)

        answer = { UpdateCheck.Offer(OFFER) }
        back(flow, 1.minutes)
        assertEquals(UpdateState.Offered(OFFER), flow.state.value)
        back(flow, 59.minutes)
        assertEquals("an answered check counts for the hour again", 3, checks)
    }

    /** The database that names the channel did not open: no server was asked. */
    @Test
    fun aCheckThatCouldNotStartIsMadeAgainAtTheNextReturnAMinuteLater() = runTest {
        answer = { error("no database") }
        val flow = offered()
        back(flow, 59.seconds)
        assertEquals(1, checks)

        answer = { UpdateCheck.Offer(OFFER) }
        back(flow, 1.seconds)
        assertEquals(UpdateState.Offered(OFFER), flow.state.value)
    }

    @Test
    fun theMinuteRunsFromTheEndOfTheFailedCheck() = runTest {
        answer = { UpdateCheck.NotChecked(NotCheckedReason.NETWORK) }
        beforeAnswer = { now += 40.seconds }
        val flow = offered()
        back(flow, 30.seconds)
        assertEquals(1, checks)
        back(flow, 30.seconds)
        assertEquals(2, checks)
    }

    @Test
    fun anyAnswerOfTheServerCountsForTheHour() = runTest {
        val answers = listOf(
            UpdateCheck.NotChecked(NotCheckedReason.RATE_LIMITED, 403),
            UpdateCheck.NotChecked(NotCheckedReason.HTTP_STATUS, 404),
            UpdateCheck.NotChecked(NotCheckedReason.HTTP_STATUS, 503),
            UpdateCheck.NotChecked(NotCheckedReason.INVALID_RESPONSE),
        )
        answers.forEach {
            checks = 0
            answer = { it }
            val flow = offered()
            back(flow, 59.minutes)
            assertEquals("$it", 1, checks)
            back(flow, 1.minutes)
            assertEquals("$it", 2, checks)
        }
    }

    @Test
    fun anOfferPutOffComesBackAfterADayOnly() = runTest {
        val flow = offered()
        flow.dismiss()
        back(flow, 22.hours)
        assertEquals(2, checks)
        assertEquals(UpdateState.Idle, flow.state.value)
        back(flow, 1.hours + 59.minutes)
        assertEquals(3, checks)
        assertEquals(UpdateState.Idle, flow.state.value)
        back(flow, 1.hours)
        assertEquals(UpdateState.Offered(OFFER), flow.state.value)
    }

    @Test
    fun aNewerVersionThanTheOnePutOffIsOfferedAtOnce() = runTest {
        val flow = offered()
        flow.dismiss()
        val newer = OFFER.copy(versionCode = 30, versionName = "0.3.0")
        answer = { UpdateCheck.Offer(newer) }
        back(flow, 1.hours)
        assertEquals(UpdateState.Offered(newer), flow.state.value)
    }

    @Test
    fun aNewProcessOffersAgainWhatWasPutOff() = runTest {
        offered().dismiss()
        assertEquals(UpdateState.Offered(OFFER), offered().state.value)
    }

    @Test
    fun anUpdateGivenUpOrFailedIsPutOffToo() = runTest {
        listOf(InstallOutcome.FAILED, InstallOutcome.CANCELLED).forEach { outcome ->
            checks = 0
            files = FakeUpdateFiles(verified())
            installer = FakeInstaller(outcome)
            val flow = offered()
            flow.install()
            runCurrent()
            flow.dismiss()
            back(flow, 2.hours)
            assertEquals(2, checks)
            assertEquals("$outcome", UpdateState.Idle, flow.state.value)
        }
    }

    @Test
    fun anOfferLeftUnansweredFollowsTheNextCheck() = runTest {
        val flow = offered()
        answer = { UpdateCheck.NotChecked(NotCheckedReason.NETWORK) }
        back(flow, 1.hours)
        assertEquals("still there without network", UpdateState.Offered(OFFER), flow.state.value)

        val newer = OFFER.copy(versionCode = 30, versionName = "0.3.0")
        answer = { UpdateCheck.Offer(newer) }
        back(flow, 1.hours)
        assertEquals(UpdateState.Offered(newer), flow.state.value)

        answer = { UpdateCheck.UpToDate }
        back(flow, 1.hours)
        assertEquals("withdrawn", UpdateState.Idle, flow.state.value)
    }

    @Test
    fun anAnswerGivenDuringANewCheckWins() = runTest {
        val flow = offered()
        val network = CompletableDeferred<Unit>()
        val newer = OFFER.copy(versionCode = 30, versionName = "0.3.0")
        answer = { UpdateCheck.Offer(newer) }
        beforeAnswer = { withContext(NonCancellable) { network.await() } }
        files.gate = CompletableDeferred()
        back(flow, 1.hours)
        assertEquals(2, checks)
        flow.install()
        network.complete(Unit)
        runCurrent()
        assertEquals(UpdateState.Downloading(OFFER), flow.state.value)

        // The version of the interrupted check was never shown: only the one given up is put off.
        flow.dismiss()
        beforeAnswer = {}
        back(flow, 1.hours)
        assertEquals(UpdateState.Offered(newer), flow.state.value)
    }

    @Test
    fun aReturnFromTheScreensOfTheSystemChecksNothingAndKeepsTheStep() = runTest {
        permission.allowed = false
        val flow = offered()
        flow.install()
        back(flow, 2.hours)
        assertEquals(UpdateState.NeedsPermission(OFFER, null), flow.state.value)

        files.gate = CompletableDeferred()
        installer.gate = CompletableDeferred()
        permission.allowed = true
        flow.permissionReturned()
        back(flow, 2.hours)
        assertEquals(UpdateState.Downloading(OFFER), flow.state.value)

        files.gate?.complete(Unit)
        runCurrent()
        back(flow, 2.hours)
        assertEquals(UpdateState.Installing(OFFER), flow.state.value)
        assertEquals(1, checks)
        assertEquals(1, files.downloads)
    }

    @Test
    fun theLeftoversOfAnEarlierProcessAreDroppedBeforeTheCheckEvenWithoutOffer() = runTest {
        answer = { UpdateCheck.UpToDate }
        flow().opened()
        runCurrent()
        assertEquals(listOf("clear", "check"), files.calls)
        assertEquals(1, installer.staleDropped)
    }

    @Test
    fun nothingIsShownWithoutAnOffer() = runTest {
        val answers = listOf<() -> UpdateCheck>(
            { UpdateCheck.UpToDate },
            { UpdateCheck.NotChecked(NotCheckedReason.HTTP_STATUS, 404) },
            { throw IllegalStateException("database") },
        )
        answers.forEach {
            answer = it
            val flow = flow()
            flow.opened()
            runCurrent()
            assertEquals(UpdateState.Idle, flow.state.value)
        }
        assertEquals(3, checks)
    }

    @Test
    fun laterIsNotAskedAgainAtOnce() = runTest {
        val flow = offered()
        flow.dismiss()
        flow.opened()
        runCurrent()
        assertEquals(UpdateState.Idle, flow.state.value)
        assertEquals(1, checks)
    }

    @Test
    fun withoutThePermissionNothingIsDownloadedUntilItIsGranted() = runTest {
        val settings = Intent("settings")
        permission.allowed = false
        permission.settings = settings
        val flow = offered()
        flow.install()
        runCurrent()
        assertEquals(UpdateState.NeedsPermission(OFFER, settings), flow.state.value)

        flow.permissionReturned()
        runCurrent()
        assertEquals("came back without granting", UpdateState.NeedsPermission(OFFER, settings), flow.state.value)
        assertEquals(0, files.downloads)

        permission.allowed = true
        flow.permissionReturned()
        runCurrent()
        assertEquals(1, files.downloads)
        assertEquals(1, installer.files.size)
    }

    @Test
    fun aReturnToTheAppStartsNothingOutsideThePermissionStep() = runTest {
        val flow = offered()
        flow.permissionReturned()
        runCurrent()
        assertEquals(UpdateState.Offered(OFFER), flow.state.value)
    }

    @Test
    fun theVerifiedFileIsInstalledThenDeleted() = runTest {
        val flow = offered()
        flow.install()
        assertEquals(UpdateState.Downloading(OFFER), flow.state.value)
        runCurrent()
        assertEquals(listOf(verified().file), installer.files)
        assertEquals(listOf("download", "clear"), files.calls)
        assertEquals(UpdateState.Idle, flow.state.value)
    }

    @Test
    fun askingTwiceDownloadsOnce() = runTest {
        files.gate = CompletableDeferred()
        val flow = offered()
        flow.install()
        flow.install()
        runCurrent()
        assertEquals(1, files.downloads)
    }

    @Test
    fun aRefusedDownloadSaysWhyAndCanBeTriedAgain() = runTest {
        files = FakeUpdateFiles(UpdateDownload.Refused(DownloadRefusal.NETWORK), verified())
        val flow = offered()
        flow.install()
        runCurrent()
        assertEquals(UpdateState.Refused(OFFER, DownloadRefusal.NETWORK), flow.state.value)
        assertTrue(installer.files.isEmpty())

        flow.install()
        runCurrent()
        assertEquals(UpdateState.Idle, flow.state.value)
        assertEquals(1, installer.files.size)
    }

    @Test
    fun aFileClearedFromTheCacheIsDownloadedOnceMore() = runTest {
        files = FakeUpdateFiles(verified("first"), verified("second"))
        installer = FakeInstaller(InstallOutcome.FILE_MISSING, InstallOutcome.INSTALLED)
        val flow = offered()
        flow.install()
        runCurrent()
        assertEquals(listOf("first", "second"), installer.files.map { it.name })
        assertEquals(UpdateState.Idle, flow.state.value)
    }

    @Test
    fun aFileClearedTwiceIsAFailure() = runTest {
        files = FakeUpdateFiles(verified(), verified(), verified())
        installer = FakeInstaller(InstallOutcome.FILE_MISSING, InstallOutcome.FILE_MISSING, InstallOutcome.INSTALLED)
        val flow = offered()
        flow.install()
        runCurrent()
        assertEquals(listOf("download", "download", "clear"), files.calls)
        assertEquals(UpdateState.NotInstalled(cancelled = false), flow.state.value)
    }

    @Test
    fun everyOtherEndDeletesTheFileAndIsSaid() = runTest {
        val ends = mapOf(
            InstallOutcome.FAILED to UpdateState.NotInstalled(cancelled = false),
            InstallOutcome.CANCELLED to UpdateState.NotInstalled(cancelled = true),
            InstallOutcome.NO_SPACE to UpdateState.Refused(OFFER, DownloadRefusal.NO_SPACE),
        )
        ends.forEach { (outcome, expected) ->
            files = FakeUpdateFiles(verified())
            installer = FakeInstaller(outcome)
            val flow = offered()
            var shownWhenCleared: UpdateState? = null
            files.onClear = { shownWhenCleared = flow.state.value }
            flow.install()
            runCurrent()
            assertEquals(expected, flow.state.value)
            assertEquals("deleted before the end is shown", UpdateState.Installing(OFFER), shownWhenCleared)
            assertEquals(listOf("download", "clear"), files.calls)
        }
    }

    @Test
    fun theConfirmationOfTheSystemIsHandedOverOnce() = runTest {
        val confirmation = Intent("confirm")
        installer.confirmation = confirmation
        installer.gate = CompletableDeferred()
        val flow = offered()
        flow.install()
        runCurrent()
        assertEquals(UpdateState.Installing(OFFER, confirmation), flow.state.value)

        flow.confirmationLaunched(started = true)
        assertEquals(UpdateState.Installing(OFFER, null), flow.state.value)
    }

    @Test
    fun aConfirmationThatCannotBeShownIsAFailure() = runTest {
        installer.confirmation = Intent("confirm")
        installer.gate = CompletableDeferred()
        val flow = offered()
        flow.install()
        runCurrent()
        flow.confirmationLaunched(started = false)
        runCurrent()
        assertEquals(UpdateState.NotInstalled(cancelled = false), flow.state.value)
        assertEquals(listOf("download", "clear"), files.calls)
    }

    @Test
    fun givingUpStopsTheDownloadOrTheInstallationAndDeletesTheFile() = runTest {
        files.gate = CompletableDeferred()
        val downloading = offered()
        downloading.install()
        runCurrent()
        downloading.dismiss()
        assertEquals(UpdateState.Idle, downloading.state.value)
        files.gate?.complete(Unit)
        runCurrent()
        assertEquals(UpdateState.Idle, downloading.state.value)
        assertTrue(installer.files.isEmpty())
        assertEquals(listOf("download", "clear"), files.calls)

        files = FakeUpdateFiles(verified())
        installer.gate = CompletableDeferred()
        val installing = offered()
        installing.install()
        runCurrent()
        installing.dismiss()
        installer.gate?.complete(Unit)
        runCurrent()
        assertEquals(UpdateState.Idle, installing.state.value)
        assertEquals(listOf("download", "clear"), files.calls)
    }

    /** What the user's search came to, once nothing is left to run. */
    private fun TestScope.searched(flow: UpdateFlow): UpdateSearch {
        val search = flow.search()
        runCurrent()
        return search.getCompleted()
    }

    @Test
    fun aSearchChecksAtOnceAndTheOpeningCountsTheHourFromIt() = runTest {
        answer = { UpdateCheck.UpToDate }
        val flow = offered()
        now += 5.minutes
        assertEquals(UpdateSearch.UP_TO_DATE, searched(flow))
        assertEquals(2, checks)
        back(flow, 59.minutes)
        assertEquals("an hour from the search", 2, checks)
        back(flow, 1.minutes)
        assertEquals(3, checks)
    }

    @Test
    fun aSearchDuringTheOpeningCheckWaitsForItsAnswer() = runTest {
        val network = CompletableDeferred<Unit>()
        answer = { UpdateCheck.UpToDate }
        beforeAnswer = { network.await() }
        val flow = flow()
        flow.opened()
        runCurrent()
        val search = flow.search()
        val again = flow.search()
        runCurrent()
        assertTrue(search.isActive)
        network.complete(Unit)
        runCurrent()
        assertEquals(1, checks)
        assertEquals(UpdateSearch.UP_TO_DATE, search.getCompleted())
        assertEquals(UpdateSearch.UP_TO_DATE, again.getCompleted())
    }

    @Test
    fun anAnswerOfLessThanAMinuteIsGivenAgain() = runTest {
        answer = { UpdateCheck.UpToDate }
        val flow = offered()
        assertEquals(UpdateSearch.UP_TO_DATE, searched(flow))
        assertEquals("the opening's answer", 1, checks)
        now += 59.seconds
        searched(flow)
        assertEquals(1, checks)
        now += 1.seconds
        searched(flow)
        assertEquals(2, checks)
        now += 30.seconds
        searched(flow)
        assertEquals(2, checks)
    }

    @Test
    fun anOfferPutOffIsShownWhenTheUserSearches() = runTest {
        val flow = offered()
        flow.dismiss()
        assertEquals(UpdateSearch.OFFERED, searched(flow))
        assertEquals(UpdateState.Offered(OFFER), flow.state.value)
        assertEquals("the fresh answer", 1, checks)

        flow.dismiss()
        back(flow, 2.hours)
        assertEquals(2, checks)
        assertEquals("the opening still puts it off", UpdateState.Idle, flow.state.value)
        now += 2.minutes
        assertEquals(UpdateSearch.OFFERED, searched(flow))
        assertEquals(3, checks)
        assertEquals(UpdateState.Offered(OFFER), flow.state.value)
    }

    @Test
    fun aSearchJoiningTheOpeningCheckShowsAnOfferPutOff() = runTest {
        val flow = offered()
        flow.dismiss()
        val network = CompletableDeferred<Unit>()
        beforeAnswer = { network.await() }
        back(flow, 2.hours)
        val search = flow.search()
        network.complete(Unit)
        runCurrent()
        assertEquals(2, checks)
        assertEquals(UpdateSearch.OFFERED, search.getCompleted())
        assertEquals(UpdateState.Offered(OFFER), flow.state.value)
    }

    @Test
    fun eachAnswerIsSaid() = runTest {
        val answers = mapOf<() -> UpdateCheck, UpdateSearch>(
            { UpdateCheck.UpToDate } to UpdateSearch.UP_TO_DATE,
            { UpdateCheck.NotChecked(NotCheckedReason.NETWORK) } to UpdateSearch.NO_ANSWER,
            { UpdateCheck.NotChecked(NotCheckedReason.RATE_LIMITED, 403) } to UpdateSearch.FAILED,
            { UpdateCheck.NotChecked(NotCheckedReason.HTTP_STATUS, 500) } to UpdateSearch.FAILED,
            { UpdateCheck.NotChecked(NotCheckedReason.INVALID_RESPONSE) } to UpdateSearch.FAILED,
            { throw IllegalStateException("database") } to UpdateSearch.FAILED,
        )
        answers.forEach { (given, said) ->
            answer = given
            val flow = flow()
            assertEquals(said, searched(flow))
            assertEquals(UpdateState.Idle, flow.state.value)
        }
        assertEquals(answers.size, checks)
    }

    @Test
    fun aSearchWithoutAnswerLetsTheOpeningTryAgainAMinuteLater() = runTest {
        answer = { UpdateCheck.NotChecked(NotCheckedReason.NETWORK) }
        val flow = flow()
        assertEquals(UpdateSearch.NO_ANSWER, searched(flow))
        back(flow, 59.seconds)
        assertEquals(1, checks)
        back(flow, 1.seconds)
        assertEquals(2, checks)
    }

    @Test
    fun aStepUnderWayIsSaidAndNothingIsChecked() = runTest {
        permission.allowed = false
        val asking = offered()
        asking.install()
        assertEquals(UpdateSearch.BUSY, searched(asking))
        assertEquals(UpdateState.NeedsPermission(OFFER, null), asking.state.value)

        permission.allowed = true
        files.gate = CompletableDeferred()
        val downloading = offered()
        downloading.install()
        runCurrent()
        now += 2.hours
        assertEquals(UpdateSearch.BUSY, searched(downloading))
        assertEquals(UpdateState.Downloading(OFFER), downloading.state.value)

        installer.gate = CompletableDeferred()
        files = FakeUpdateFiles(verified())
        val installing = offered()
        installing.install()
        runCurrent()
        now += 2.hours
        assertEquals(UpdateSearch.BUSY, searched(installing))
        assertEquals(UpdateState.Installing(OFFER), installing.state.value)
        assertEquals("one check per process", 3, checks)
    }

    @Test
    fun theUsersAnswerWinsOverTheCheckASearchWaitsFor() = runTest {
        val answers = listOf<Pair<(UpdateFlow) -> Unit, UpdateState>>(
            { flow: UpdateFlow -> flow.dismiss() } to UpdateState.Idle,
            { flow: UpdateFlow -> flow.install() } to UpdateState.Downloading(OFFER),
        )
        answers.forEach { (answered, shown) ->
            checks = 0
            beforeAnswer = {}
            files = FakeUpdateFiles(verified()).apply { gate = CompletableDeferred() }
            val flow = offered()
            val network = CompletableDeferred<Unit>()
            beforeAnswer = { withContext(NonCancellable) { network.await() } }
            back(flow, 1.hours)
            val search = flow.search()
            answered(flow)
            network.complete(Unit)
            runCurrent()
            assertTrue("nothing to say", search.isCancelled)
            assertEquals(shown, flow.state.value)
            assertEquals(2, checks)
        }
    }
}
