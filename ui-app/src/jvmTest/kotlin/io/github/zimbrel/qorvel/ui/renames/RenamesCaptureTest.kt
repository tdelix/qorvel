package io.github.zimbrel.qorvel.ui.renames

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.RenameProposal
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.refresh.SameChannelReason
import io.github.zimbrel.qorvel.ui.LocalViewerLocale
import io.github.zimbrel.qorvel.ui.capture
import java.util.Locale
import kotlin.test.Test

/** What the providers probably renamed, on a phone, with large texts, from right to left and on a computer. Fictive names only. */
class RenamesCaptureTest {
    private val aurore = RenameProposal(Channel("s", "1"), "Canal Aurore", Channel("s", "2"), "FR : Canal Aurore HD", linkedSetOf(SameChannelReason.STREAM, SameChannelReason.NAME, SameChannelReason.LOGO))
    private val group = RenameProposal(ProviderGroup("s", "a"), "Sports de France et d’ailleurs", ProviderGroup("s", "b"), "FR | SPORT", setOf(SameChannelReason.STREAM))
    private val all = listOf(aurore, group)

    private fun shown(name: String, width: Int = 360, height: Int = 640, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, language: String = "fr", content: @Composable () -> Unit) {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(language))
        try {
            capture(name, width, height, fontScale, direction) { CompositionLocalProvider(LocalViewerLocale provides Locale.forLanguageTag(language), content) }
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun theList() = shown("renames-360-fr") { RenamesList(all, {}, {}) }

    @Test fun theListInTextsTwiceAsLarge() = shown("renames-360-de-text200", height = 900, fontScale = 2f, language = "de") { RenamesList(all, {}, {}) }

    @Test fun theListFromRightToLeft() = shown("renames-360-rtl", direction = LayoutDirection.Rtl) { RenamesList(all, {}, {}) }

    @Test fun theListOnAComputer() = shown("renames-1024-fr", width = 1024) { RenamesList(all, {}, {}) }

    @Test fun none() = shown("renames-none-360", language = "en") { RenamesList(emptyList(), {}, {}) }

    @Test fun theQuestion() = shown("renames-ask-360-fr") { RenameSheet(aurore, {}, {}) }

    @Test fun theQuestionInTextsTwiceAsLarge() = shown("renames-ask-360-de-text200", height = 900, fontScale = 2f, language = "de") { RenameSheet(group, {}, {}) }
}
