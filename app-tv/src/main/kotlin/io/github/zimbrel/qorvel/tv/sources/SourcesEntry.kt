package io.github.zimbrel.qorvel.tv.sources

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.profile.PinPass
import kotlinx.coroutines.flow.Flow
import org.jetbrains.compose.resources.StringResource

/** A screen that the sources lead to by one more line, [title], there as long as [isThere] says so. [screen] takes the place of all of them. */
internal class SourcesEntry(val title: StringResource, val isThere: Flow<Boolean>, val screen: @Composable (from: OpenedFromSources) -> Unit)

/**
 * What the sources give to the screen of a [SourcesEntry]: the [pass] of a child's profile that opened them, [onStop] to leave for good what plays of some of
 * them, [onLocked] when what they were opened with no longer opens them, and [onClose] for them to come back.
 */
internal class OpenedFromSources(val pass: PinPass?, val onStop: (sources: Set<String>) -> Unit, val onLocked: () -> Unit, val onClose: () -> Unit)
