package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.semantics.SemanticsNode

/** Under what covers it, as a screen under the settings: nothing reads it, but the unmerged tree has it still. */
internal fun SemanticsNode.isCovered(): Boolean = generateSequence(parent) { it.parent }.any { it.config.isClearingSemantics }
