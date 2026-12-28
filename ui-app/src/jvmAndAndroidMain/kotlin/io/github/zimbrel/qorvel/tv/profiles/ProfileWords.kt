package io.github.zimbrel.qorvel.tv.profiles

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.profiles_cap_now
import io.github.zimbrel.qorvel.resources.profiles_cap_years
import io.github.zimbrel.qorvel.resources.profiles_child
import io.github.zimbrel.qorvel.resources.profiles_current
import org.jetbrains.compose.resources.stringResource
import java.text.BreakIterator
import java.util.Locale

/** What stands for a profile in its round: the first letter of its [name] as it is shown, whole whatever it is made of. */
fun profileInitial(name: String): String {
    val shown = name.trim()
    val letters = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(shown) }
    letters.first()
    val end = letters.next()
    return if (end == BreakIterator.DONE) "" else shown.substring(0, end).uppercase(Locale.ROOT)
}

/** What is said of [profile] under its name, null when there is nothing to say: whether it [isCurrent], a child's, up to which age. */
@Composable
fun profileAbout(profile: ViewerProfile, isCurrent: Boolean): String? = listOfNotNull(
    stringResource(Res.string.profiles_current).takeIf { isCurrent },
    stringResource(Res.string.profiles_child).takeIf { profile.isChild },
    profile.ratingCap?.let { stringResource(Res.string.profiles_cap_now, stringResource(Res.string.profiles_cap_years, it)) },
).joinToString(" · ").takeIf { it.isNotEmpty() }
