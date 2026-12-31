package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.db.MovieResume
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.movies_elsewhere
import io.github.zimbrel.qorvel.resources.movies_elsewhere_unnamed
import io.github.zimbrel.qorvel.resources.movies_resume
import io.github.zimbrel.qorvel.resources.movies_resume_on
import org.jetbrains.compose.resources.stringResource

/** The name of the other device that this was stopped on, on one line and cut where it is too long for a button; null when there is none to say. */
val MovieResume.otherDevice: String? get() = otherDevice(NAME_ON_A_BUTTON)

/** The same, cut to [length]. */
fun MovieResume.otherDevice(length: Int): String? = stoppedOn?.let { shortened(it, length) }

/** What the button that resumes there says. */
@Composable
fun resumeLabel(resume: MovieResume): String {
    val at = shownPosition(resume.positionMs)
    return resume.otherDevice?.let { stringResource(Res.string.movies_resume_on, at, it) } ?: stringResource(Res.string.movies_resume, at)
}

/** What is said in the place of a movie that the [device] of that name, empty when it gave none, may be playing. */
@Composable
fun saidElsewhere(device: String): String {
    val name = shortened(device, NAME_IN_A_SENTENCE)
    return if (name == null) stringResource(Res.string.movies_elsewhere_unnamed) else stringResource(Res.string.movies_elsewhere, name)
}

/** A name typed on another device: null when there is nothing to read in it. */
private fun shortened(name: String, length: Int): String? {
    val whole = name.split(BLANKS).filter { it.isNotEmpty() }.joinToString(" ")
    // Not in the middle of a character of two units.
    val cut = if (whole.getOrNull(length - 1)?.isHighSurrogate() == true) length - 1 else length
    return (if (whole.length > length) whole.take(cut).trimEnd() + "…" else whole).ifEmpty { null }
}

private val BLANKS = Regex("[\\s\\p{C}]+")
private const val NAME_ON_A_BUTTON = 24
private const val NAME_IN_A_SENTENCE = 60
