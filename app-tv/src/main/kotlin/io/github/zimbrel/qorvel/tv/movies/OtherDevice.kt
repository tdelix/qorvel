package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.movies_elsewhere_help
import io.github.zimbrel.qorvel.ui.movies.saidElsewhere
import org.jetbrains.compose.resources.stringResource

/** What is said in the place of a movie that the [device] of that name may be playing, and what the keys do then. */
@Composable
internal fun elsewhereNotice(device: String): String = saidElsewhere(device) + "\n" + stringResource(Res.string.movies_elsewhere_help)

/** The buttons of a card, all as wide: as usual, and as wide as what they say once they name a device. */
internal fun Modifier.asWideAsSaid(namesADevice: Boolean): Modifier = if (namesADevice) widthIn(min = CARD_BUTTON).width(IntrinsicSize.Max) else width(CARD_BUTTON)
