package io.github.zimbrel.qorvel.spec.store

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.JUnitCore
import org.junit.runner.Request

/** The suite is worth something only if it fails on a wrong storage: each fault below must make its case fall, the reference must not. */
class FaultsAreDetectedTest {
    private fun run(cls: Class<*>, method: String) = JUnitCore().run(Request.method(cls, method))

    private fun detects(faulty: Class<*>, reference: Class<*>, method: String) {
        val good = run(reference, method)
        assertEquals("the reference passes $method", 0, good.failureCount)
        assertEquals("the reference plays $method", 0, good.assumptionFailureCount)
        val bad = run(faulty, method)
        assertEquals("${faulty.simpleName} plays $method", 0, bad.assumptionFailureCount)
        assertEquals("${faulty.simpleName} fails $method", 1, bad.failureCount)
    }

    @Test
    fun anEntryLostInConcurrentAppends() = detects(
        FaultyLosesEntriesConformance::class.java,
        InMemoryConformanceTest::class.java,
        "twoDevicesAppendingAtOnceLoseNothingAndEveryoneReadsTheSameOrder",
    )

    @Test
    fun aBatchHalfWritten() = detects(
        FaultyHalfBatchConformance::class.java,
        InMemoryConformanceTest::class.java,
        "anIdentifierWithOtherBytesIsRefusedAndTheWholeBatchStoresNothing",
    )

    @Test
    fun theAttachmentsOfABatchForgotten() {
        detects(FaultyForgottenNamesConformance::class.java, InMemoryConformanceTest::class.java, "aBatchThatNamesAnAttachmentThatIsNotThereStoresNothingAndPassesOnceItIs")
        detects(FaultyForgottenNamesConformance::class.java, InMemoryConformanceTest::class.java, "anAttachmentThatNoEntryNamedGoesAfterThirtyDaysAndNoOther")
    }

    @Test
    fun anEntryOfAnOlderEpochTakenForStored() = detects(
        FaultyOldEpochConformance::class.java,
        InMemoryConformanceTest::class.java,
        "anEntrySealedUnderAnOlderEpochThanTheKeyringInForceIsRefusedAndNothingIsStored",
    )

    @Test
    fun anEntryOfALaterEpochTakenForStored() = detects(
        FaultyLaterEpochConformance::class.java,
        InMemoryConformanceTest::class.java,
        "anEntryOfALaterEpochThanTheKeyringInForceIsRefusedUntilThatKeyringIsThere",
    )

    @Test
    fun aCursorThatSkipsAnEntry() = detects(
        FaultyCursorSkipsConformance::class.java,
        InMemoryConformanceTest::class.java,
        "readingFromACursorGivesOnlyWhatCameAfterIt",
    )

    @Test
    fun aSnapshotPurgedTooEarly() = detects(
        FaultyEarlyPurgeConformance::class.java,
        InMemoryConformanceTest::class.java,
        "whatASnapshotCoversIsKeptThirtyDaysAndThenDeleted",
    )

    @Test
    fun anAttachmentCutShortThatIsVisible() = detects(
        FaultyCutAttachmentConformance::class.java,
        InMemoryConformanceTest::class.java,
        "anAttachmentCutShortLeavesNothingVisibleAndCanBeSentAgain",
    )

    @Test
    fun twoKeyringSwapsFromTheSameVersionBothAccepted() {
        detects(FaultyTwoSwapsConformance::class.java, InMemoryConformanceTest::class.java, "twoSwapsFromTheSameVersionAtOnceLetExactlyOneWin")
        detects(FaultyTwoSwapsConformance::class.java, InMemoryConformanceTest::class.java, "aSwapFromAVersionThatIsNoLongerInForceIsRefused")
    }

    @Test
    fun theOldRecoveryPointerKept() = detects(
        FaultyOldPointerConformance::class.java,
        InMemoryRecoveryConformanceTest::class.java,
        "aNewCodeKeepsTheSameVaultAndReplacesThePointerAtOnce",
    )

    @Test
    fun aKeyringOfTheWordsTakenWhateverTheySaw() = detects(
        FaultyUnseenConformance::class.java,
        InMemoryRecoveryConformanceTest::class.java,
        "theWordsSetNothingAsideButWhatTheySaw",
    )

    @Test
    fun devicesThatStayThoughTheWordsDoNotKeepThem() = detects(
        FaultyCutsNobodyConformance::class.java,
        InMemoryRecoveryConformanceTest::class.java,
        "theWordsCutEveryoneOffButThoseTheyKeepAtOnce",
    )

    @Test
    fun devicesCutOffThoughTheKeyringChanged() = detects(
        FaultyCutsFirstConformance::class.java,
        InMemoryRecoveryConformanceTest::class.java,
        "theWordsCutNobodyOffWhereAnythingElseCameMeanwhile",
    )

    @Test
    fun theSuitesAreNotEmpty() {
        assertEquals(39, cases(StoreConformance::class.java))
        assertEquals(10, cases(RecoveryConformance::class.java))
    }

    private fun cases(cls: Class<*>) = cls.methods.count { it.isAnnotationPresent(Test::class.java) }

    /** The exact count of cases played and skipped by each storage of the repository. */
    @Test
    fun inMemoryPlaysEverythingButTheCaseOfAStorageWithoutCompareAndSwap() {
        val r = JUnitCore().run(InMemoryConformanceTest::class.java)
        assertEquals(0, r.failureCount)
        assertEquals(1, r.assumptionFailureCount)
        assertEquals(38, 39 - r.assumptionFailureCount)
    }

    @Test
    fun withoutCompareAndSwapTwoCasesAreSkippedAndTheForkVariantIsPlayed() {
        val r = JUnitCore().run(InMemoryWithoutCasConformanceTest::class.java)
        assertEquals(0, r.failureCount)
        assertEquals(2, r.assumptionFailureCount)
    }

    @Test
    fun theRecoveryCasesAreAllPlayedByTheReference() {
        val r = JUnitCore().run(InMemoryRecoveryConformanceTest::class.java)
        assertEquals(0, r.failureCount)
        assertEquals(0, r.assumptionFailureCount)
    }
}
