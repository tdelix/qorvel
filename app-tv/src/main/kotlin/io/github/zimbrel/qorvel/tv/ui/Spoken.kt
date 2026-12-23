package io.github.zimbrel.qorvel.tv.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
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

/** For a window that opens over the screen: [texts], what it asks, are read aloud as it comes. The focus goes to one of its buttons, which says nothing of them. */
internal fun Modifier.asking(vararg texts: String?): Modifier = semantics { paneTitle = texts.filterNotNull().joinToString(" ") }
