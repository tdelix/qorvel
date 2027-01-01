package io.github.zimbrel.qorvel.core.classify

/**
 * What the channel database says of a channel it knows. [theme] is null when none of its categories has one: the other
 * hints then tell it; [country] is null when it names none: the other hints tell it too.
 */
data class DatabaseVerdict(
    val country: CountryDetection?,
    val theme: ThemeDetection?,
    val isAdult: Boolean,
)

/**
 * Reads a channel in the channel database and in the app's own list beside it: the list first, for the country it
 * corrects, the theme and the adult flag; the database after, by the first of its categories that has a theme. The
 * category that makes a channel adult is never a theme. Pure and without state once built.
 */
class DatabaseClassifier(dictionaries: ClassifyDictionaries, private val database: ChannelDatabase) {
    private val categories = dictionaries.themes.categories

    /** [place] is what the other hints of the channel say, read before: it tells apart a name several channels share. */
    fun classify(place: DetectedPlace, tvgId: String?, guideId: String?, name: String?): DatabaseVerdict? {
        val found = database.find(tvgId, guideId, name, (place as? DetectedPlace.Country)?.code) ?: return null
        val listed = database.listed(found.id)
        val country = when {
            listed != null && listed.country != found.country -> CountryDetection(DetectedPlace.Country(listed.country), CountryOrigin.QORVEL_LIST)
            else -> found.country?.let { CountryDetection(DetectedPlace.Country(it), CountryOrigin.IPTV_ORG) }
        }
        val theme = listed?.let { ThemeDetection(it.theme, ThemeOrigin.QORVEL_LIST) }
            ?: found.categories.firstNotNullOfOrNull { category -> categories[category]?.takeIf { it != ThemeDictionary.ADULT } }
                ?.let { ThemeDetection(it, ThemeOrigin.IPTV_ORG) }
        val isAdult = found.isAdult || listed?.isAdult == true || found.categories.any { categories[it] == ThemeDictionary.ADULT }
        return DatabaseVerdict(country, theme, isAdult)
    }

    /**
     * The theme a wider search finds ([ChannelDatabase.near]) for a channel the exact search did not: by the theme the app's own list
     * gives a channel, else by the first of its categories that has one, never adult.
     */
    fun near(place: DetectedPlace, tvgId: String?, name: String?): NearTheme? =
        database.near(tvgId, name, place) { channel ->
            database.listed(channel.id)?.theme
                ?: channel.categories.firstNotNullOfOrNull { category -> categories[category]?.takeIf { it != ThemeDictionary.ADULT } }
        }
}
