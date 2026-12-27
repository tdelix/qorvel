package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.remember
import io.github.zimbrel.qorvel.tv.device.Preparation
import io.github.zimbrel.qorvel.tv.device.PreparationGate
import kotlinx.coroutines.awaitCancellation
import org.junit.Test

/** The preparation of the first launch, its witness list held at the top: the bench would scroll it. */
class PreparationScreenshotTest : ScreenshotTest() {

    @Test
    fun theBenchScreen() = screenshots("preparation") {
        val preparation = remember { Preparation(benchDue = { true }, record = {}) }
        AppScreen { PreparationGate(preparation, measure = { awaitCancellation() }) {} }
    }
}
