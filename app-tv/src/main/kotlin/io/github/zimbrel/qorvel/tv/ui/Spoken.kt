package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Reads [text] aloud each time it changes, and shows nothing: for what is reached without the focus of the system, which would say it. */
@Composable
internal fun Told(text: String) = Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = text })

/** [Told] of the [line] the remote is on in a panel, with the [title] of the panel as it opens, and not again from line to line. */
@Composable
internal fun ToldLine(title: String, line: String) {
    val first = remember(title) { line }
    var hasMoved by remember(title) { mutableStateOf(false) }
    LaunchedEffect(title, line) { if (line != first) hasMoved = true }
    Told(if (hasMoved || line != first) line else "$title, $line")
}

/** [text] of a line, and the [action] of OK on it: the first time, then where it is not that of the line before. */
@Composable
internal fun withAction(text: String, action: String): String {
    val before = remember { arrayOfNulls<String>(1) }
    val isNew = remember(text, action) { action != before[0] }
    SideEffect { before[0] = action }
    return if (isNew && action.isNotEmpty()) "$text, $action" else text
}

/** For a window that opens over the screen: [texts], what it asks, are read aloud as it comes. The focus goes to one of its buttons, which says nothing of them. */
internal fun Modifier.asking(vararg texts: String?): Modifier = semantics { paneTitle = sentences(texts.filterNotNull()) }

/** [texts] one after the other, a stop between two for the voice to rest where the first has none of its own. */
private fun sentences(texts: List<String>): String = texts.reduceOrNull { said, text -> said + (if (said.isEmpty() || said.last() in STOPS) " " else ". ") + text }.orEmpty()

private const val STOPS = ".?!…:"
