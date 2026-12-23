package io.github.zimbrel.qorvel.tv.ui.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.list_country_unknown
import io.github.zimbrel.qorvel.resources.list_favourites
import io.github.zimbrel.qorvel.resources.list_recent
import io.github.zimbrel.qorvel.resources.theme_documentary
import io.github.zimbrel.qorvel.resources.theme_entertainment
import io.github.zimbrel.qorvel.resources.theme_general
import io.github.zimbrel.qorvel.resources.theme_kids
import io.github.zimbrel.qorvel.resources.theme_m6_plus
import io.github.zimbrel.qorvel.resources.theme_molotov
import io.github.zimbrel.qorvel.resources.theme_movies
import io.github.zimbrel.qorvel.resources.theme_music
import io.github.zimbrel.qorvel.resources.theme_news
import io.github.zimbrel.qorvel.resources.theme_other
import io.github.zimbrel.qorvel.resources.theme_pluto_tv
import io.github.zimbrel.qorvel.resources.theme_radio
import io.github.zimbrel.qorvel.resources.theme_rakuten_tv
import io.github.zimbrel.qorvel.resources.theme_regional
import io.github.zimbrel.qorvel.resources.theme_religion
import io.github.zimbrel.qorvel.resources.theme_samsung_tv_plus
import io.github.zimbrel.qorvel.resources.theme_series
import io.github.zimbrel.qorvel.resources.theme_sport
import io.github.zimbrel.qorvel.resources.theme_tf1_plus
import io.github.zimbrel.qorvel.resources.theme_vod_entertainment
import io.github.zimbrel.qorvel.resources.theme_vod_kids
import org.jetbrains.compose.resources.stringResource
import java.util.Locale

/**
 * The language of who reads the interface: on Android that of the configuration of the screen, which a language chosen in the settings
 * replaces, and not that of the system.
 */
expect val LocalReader: ProvidableCompositionLocal<Locale>

/** Every theme of `themes.json`, by its key: one missing would be shown as an unknown theme. */
val THEMES = mapOf(
    "sport" to Res.string.theme_sport,
    "news" to Res.string.theme_news,
    "kids" to Res.string.theme_kids,
    "movies" to Res.string.theme_movies,
    "music" to Res.string.theme_music,
    "documentary" to Res.string.theme_documentary,
    "general" to Res.string.theme_general,
    "entertainment" to Res.string.theme_entertainment,
    "series" to Res.string.theme_series,
    "religion" to Res.string.theme_religion,
    "other" to Res.string.theme_other,
    "radio" to Res.string.theme_radio,
    "regional" to Res.string.theme_regional,
    "vod_entertainment" to Res.string.theme_vod_entertainment,
    "vod_kids" to Res.string.theme_vod_kids,
    "pluto_tv" to Res.string.theme_pluto_tv,
    "samsung_tv_plus" to Res.string.theme_samsung_tv_plus,
    "rakuten_tv" to Res.string.theme_rakuten_tv,
    "tf1_plus" to Res.string.theme_tf1_plus,
    "molotov" to Res.string.theme_molotov,
    "m6_plus" to Res.string.theme_m6_plus,
)

/** Two letters: anything else is a region (`LATAM`), which no language names. */
private val COUNTRY_CODE = Regex("[A-Z]{2}")

/** What a theme is called, null for one the app does not know. */
@Composable
fun themeName(code: String?): String? = THEMES[code]?.let { stringResource(it) }

/** What a country is called in the language of the interface, null for a region. */
@Composable
fun countryName(code: String?): String? = countryName(code, LocalReader.current)

fun countryName(code: String?, reader: Locale): String? =
    code?.takeIf(COUNTRY_CODE::matches)?.let { Locale.Builder().setRegion(it).build().getDisplayCountry(reader) }

/** The title of a country of the list; a region keeps its code. */
@Composable
fun countryTitle(code: String?): String = countryName(code) ?: code ?: stringResource(Res.string.list_country_unknown)

/** The title of a group of the list, under its country where there are two levels; [name] is the one it was given. */
@Composable
fun groupTitle(container: OrderContainer, name: String?): String = name ?: when (container) {
    OrderContainer.Favourites -> stringResource(Res.string.list_favourites)
    OrderContainer.Recent -> stringResource(Res.string.list_recent)
    is Country -> countryTitle(container.code)
    is Theme -> themeTitle(container.code)
    is CountryTheme -> themeTitle(container.theme)
    else -> container.encode()
}

/** The title of a theme of the list; the channels of none are with the others. */
@Composable
fun themeTitle(code: String?): String = themeName(code) ?: stringResource(Res.string.theme_other)
