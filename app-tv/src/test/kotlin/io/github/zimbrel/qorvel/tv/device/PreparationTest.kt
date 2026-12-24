package io.github.zimbrel.qorvel.tv.device

import io.github.zimbrel.qorvel.tv.device.Preparation.Step
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PreparationTest {
    private val recorded = mutableListOf<Double?>()

    @Test
    fun aBenchNotDueEndsThePreparationWithoutAResult() = runTest {
        val preparation = Preparation({ false }, recorded::add)
        assertEquals(Step.CHECKING, preparation.step.value)
        preparation.check()
        assertEquals(Step.DONE, preparation.step.value)
        assertEquals(emptyList<Double?>(), recorded)
    }

    @Test
    fun aDueBenchIsRecordedOnceAndNeverRunsAgain() = runTest {
        val preparation = Preparation({ true }, recorded::add)
        preparation.check()
        assertEquals(Step.BENCH, preparation.step.value)
        preparation.finish(0.25)
        preparation.finish(null)
        preparation.check()
        assertEquals(Step.DONE, preparation.step.value)
        assertEquals(listOf<Double?>(0.25), recorded)
    }

    @Test
    fun anAnswerAfterTheEndDoesNotBringTheScreenBack() = runTest {
        val answer = CompletableDeferred<Boolean>()
        val preparation = Preparation({ answer.await() }, recorded::add)
        launch { preparation.check() }
        runCurrent()
        preparation.finish()
        answer.complete(true)
        runCurrent()
        assertEquals(Step.DONE, preparation.step.value)
        assertEquals("a bench that never ran is left for the next launch", emptyList<Double?>(), recorded)
    }
}
