package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.tv.ui.text.countryTitle
import io.github.zimbrel.qorvel.tv.ui.text.groupTitle

/** The title of a group, with its country where there are two levels; [name] is the one it was given. */
@Composable
fun fullTitle(container: OrderContainer, name: String?): String {
    val title = groupTitle(container, name)
    return if (container is CountryTheme) "${countryTitle(container.country)} · $title" else title
}
