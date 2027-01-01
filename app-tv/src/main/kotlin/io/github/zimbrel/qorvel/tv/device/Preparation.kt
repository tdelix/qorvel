package io.github.zimbrel.qorvel.tv.device

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/**
 * The preparation before the first screen: is the hardware bench due, then the bench itself. One per
 * process, so that a new activity does not start it over once [Step.DONE]; whatever is offered at launch (an
 * update) waits for that step.
 *
 * @param benchDue whether the bench is to run for this version.
 * @param record stores the share of slow frames, null for a bench without result.
 */
class Preparation(private val benchDue: suspend () -> Boolean, private val record: (Double?) -> Unit) {

    enum class Step { CHECKING, BENCH, DONE }

    private val mutableStep = MutableStateFlow(Step.CHECKING)
    val step: StateFlow<Step> = mutableStep.asStateFlow()

    /** Leaves [Step.CHECKING], unless [finish] already did. */
    suspend fun check() {
        if (step.value != Step.CHECKING) return
        val next = if (benchDue()) Step.BENCH else Step.DONE
        mutableStep.compareAndSet(Step.CHECKING, next)
    }

    /**
     * Ends the preparation. A bench that ran is recorded, even without result: a device where it never ends
     * would wait for it at each launch. Before the bench nothing is: it runs at the next launch.
     */
    fun finish(slowFrameShare: Double? = null) {
        if (mutableStep.getAndUpdate { Step.DONE } == Step.BENCH) record(slowFrameShare)
    }
}
