package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onFirst

/** What is drawn of the window at [at], in pixels. To be used with the native graphics. */
internal fun ComposeTestRule.colorAt(at: Offset): Color = onAllNodes(isRoot()).onFirst().captureToImage().toPixelMap()[at.x.toInt(), at.y.toInt()]

/** The ground of what [node] is, inside any edge and before its text. */
internal fun ComposeTestRule.groundOf(node: SemanticsNodeInteraction): Color = colorAt(node.fetchSemanticsNode().boundsInRoot.centerLeft + Offset(4f, 0f))
