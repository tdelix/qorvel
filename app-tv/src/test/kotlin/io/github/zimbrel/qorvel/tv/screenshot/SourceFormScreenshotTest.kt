package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.refresh.SetAside
import io.github.zimbrel.qorvel.tv.sources.DataFailure
import io.github.zimbrel.qorvel.tv.sources.SavedSource
import io.github.zimbrel.qorvel.tv.sources.SourceField
import io.github.zimbrel.qorvel.tv.sources.SourceFailure
import io.github.zimbrel.qorvel.tv.sources.SourceFlow
import io.github.zimbrel.qorvel.tv.sources.SourceForm
import io.github.zimbrel.qorvel.tv.sources.SourceScreen
import io.github.zimbrel.qorvel.tv.sources.SourceState
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import org.junit.Test

/** The form of the sources, which no render level changes. Fictive values only. */
class SourceFormScreenshotTest : ScreenshotTest() {

    private val saved = listOf(SavedSource("panel", "Salon"), SavedSource("list", "Chaînes locales"))

    @Composable
    private fun Form(state: SourceState.Editing, language: String = "fr", direction: LayoutDirection = LayoutDirection.Ltr, scale: Float = 1f, onVault: (() -> Unit)? = null) =
        InterfaceLanguage(language) {
            CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDensity provides Density(LocalDensity.current.density, scale)) {
                AppScreen { SourceScreen(state, SourceFlow(CoroutineScope(Job()), { DataFailure.OTHER }) { awaitCancellation() }, onManage = {}, onVault = onVault, onBack = {}) }
            }
        }

    @Test
    fun aFirstSource() = SourceState.Editing(SourceForm()).let { state -> screenshot("source-form-first") { Form(state) } }

    /** With what each type asks for. */
    @Test
    fun aFirstSourceInLargeTexts() = SourceState.Editing(SourceForm()).let { state -> screenshot("source-form-first-large") { Form(state, "de", scale = 2f) } }

    /** With the way to the vault, where one is offered. */
    @Test
    fun aFirstSourceBesideAVault() = SourceState.Editing(SourceForm()).let { state -> screenshot("source-form-vault") { Form(state, onVault = {}) } }

    @Test
    fun aFirstSourceBesideAVaultInLargeTexts() = SourceState.Editing(SourceForm(SourceType.XTREAM), failure = SourceFailure.Failed(NetException.HttpStatus(403))).let { state ->
        screenshot("source-form-vault-large") { Form(state, "de", scale = 2f, onVault = {}) }
    }

    @Test
    fun aFirstSourceFromRightToLeft() = SourceState.Editing(SourceForm()).let { state ->
        screenshot("source-form-first-rtl") { Form(state, direction = LayoutDirection.Rtl) }
    }

    @Test
    fun anotherSource() = SourceState.Editing(SourceForm(SourceType.XTREAM), saved).let { state -> screenshot("source-form-add") { Form(state) } }

    private val aside = listOf(
        SavedSource("turn", "Salon", SetAside.WaitsItsTurn),
        SavedSource("provider", "Chaînes locales", SetAside.Failed(RefreshFailure.REFUSED)),
        SavedSource("storage", "Fichier du site", SetAside.StorageAway),
        SavedSource("address", "Lien du site", SetAside.AddressRefused),
    )

    /** Why each of those that another device added is not opened by itself. */
    @Test
    fun sourcesThatWaitInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        SourceState.Editing(SourceForm(), aside).let { state -> screenshot("source-form-aside-$language") { Form(state, language) } }
    }

    @Test
    fun sourcesThatWaitInLargeTexts() = SourceState.Editing(SourceForm(), aside).let { state -> screenshot("source-form-aside-large") { Form(state, "de", scale = 2f) } }

    /** The name proposed after the server typed. */
    @Test
    fun aNamedSource() {
        val form = SourceForm(SourceType.XTREAM).apply { this[SourceField.SERVER].setTextAndPlaceCursorAtEnd("http://panel.example:8080") }
        SourceState.Editing(form, saved).let { state -> screenshot("source-form-named") { Form(state) } }
    }

    @Test
    fun secretsThatCannotBeKept() = SourceState.Editing(SourceForm(SourceType.STALKER, saved.first()), saved, memoryOnly = true, failure = SourceFailure.Failed(NetException.HttpStatus(403)))
        .let { state -> screenshot("source-form-retype") { Form(state) } }

    /** The longest form: why it failed is read without a key, whole above the bottom. */
    @Test
    fun aRefusedSource() = SourceState.Editing(SourceForm(SourceType.XTREAM), saved, failure = SourceFailure.Failed(NetException.HttpStatus(403)))
        .let { state -> screenshot("source-form-failed") { Form(state) } }

    /** The name of the app keeps its size; the form under it grows. */
    @Test
    fun inLargeTexts() = SourceState.Editing(SourceForm(SourceType.XTREAM), saved).let { state -> screenshot("source-form-large") { Form(state, "de", scale = 2f) } }

    @Test
    fun rightToLeft() = SourceState.Editing(SourceForm(SourceType.XTREAM), saved).let { state ->
        screenshot("source-form-rtl") { Form(state, direction = LayoutDirection.Rtl) }
    }

    @Test
    fun anotherAccountInEachLanguage() = TRANSLATED_LANGUAGES.forEach { language ->
        val state = SourceState.Editing(SourceForm(SourceType.XTREAM, saved.first(), isMoved = true), saved)
        screenshot("source-form-move-$language") { Form(state, language) }
    }
}
