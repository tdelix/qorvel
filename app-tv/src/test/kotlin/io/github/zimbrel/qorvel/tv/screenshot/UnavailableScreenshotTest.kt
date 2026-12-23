package io.github.zimbrel.qorvel.tv.screenshot

import io.github.zimbrel.qorvel.tv.sources.ConfirmStartOver
import io.github.zimbrel.qorvel.tv.sources.DataFailure
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.sources.UnavailableScreen
import org.junit.Test

/** The app's data that did not open, with its messages, and the confirmation that a damaged database asks. */
class UnavailableScreenshotTest : ScreenshotTest() {

    @Test
    fun theStorageIsFull() = screenshots("unavailable-full") {
        AppScreen { UnavailableScreen(SourceState.Unavailable(DataFailure.STORAGE_FULL), onRetry = {}, onStartOver = {}) }
    }

    @Test
    fun anotherFailure() = screenshots("unavailable-other") {
        AppScreen { UnavailableScreen(SourceState.Unavailable(DataFailure.OTHER), onRetry = {}, onStartOver = {}) }
    }

    @Test
    fun theDatabaseIsDamaged() = screenshots("unavailable-damaged") {
        AppScreen { UnavailableScreen(SourceState.Unavailable(DataFailure.DAMAGED), onRetry = {}, onStartOver = {}) }
    }

    @Test
    fun startingOverIsConfirmed() = screenshots("unavailable-start-over") {
        AppScreen { ConfirmStartOver(onCancel = {}, onConfirm = {}) }
    }
}
