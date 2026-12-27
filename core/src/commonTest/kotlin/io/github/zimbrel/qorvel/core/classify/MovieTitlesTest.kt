package io.github.zimbrel.qorvel.core.classify

import kotlin.test.Test
import kotlin.test.assertEquals

/** The title shown of a movie: the label of its provider goes, a title is never cut. */
class MovieTitlesTest {

    private fun assertShown(title: String, vararg names: String) = names.forEach { assertEquals(title, MovieTitles.shown(it), it) }

    private fun assertWhole(vararg names: String) = names.forEach { assertEquals(it, MovieTitles.shown(it)) }

    @Test
    fun theLabelATitleBeginsWithGoes() = assertShown(
        "Alpha, the Return",
        "|FR| Alpha, the Return", "FR| Alpha, the Return", "FR | Alpha, the Return", "FR - Alpha, the Return", "FR: Alpha, the Return", "FR : Alpha, the Return",
        "[FR] Alpha, the Return", "(FR) Alpha, the Return", "|FR|Alpha, the Return", "[FR]Alpha, the Return", "  |FR|  Alpha, the Return ", "|FR| - Alpha, the Return",
    )

    @Test
    fun soDoesThatOfAnotherPlaceLanguageOrVersion() = assertShown(
        "Alpha",
        "|EN| Alpha", "EN - Alpha", "DE: Alpha", "UK| Alpha", "[MEX] Alpha", "(US) Alpha", "|IT| Alpha", "IT| Alpha", "[IT] Alpha", "EX-YU - Alpha", "MULTI - Alpha",
        "[VOSTFR] Alpha", "VF: Alpha", "[4K] Alpha", "|TOP| Alpha",
    )

    @Test
    fun severalInARowGo() = assertShown("Alpha", "|FR| [4K] Alpha", "|FR| FR - Alpha", "[FR][VOSTFR] Alpha", "|FR|4K| Alpha")

    @Test
    fun aTitleWithoutALabelIsWhole() = assertWhole(
        "IT", "It - Chapter Two", "It: Chapter Two", "IT - Chapter Two", "IT: CHAPTER TWO", "US", "Us", "M", "X-Men", "X-MEN: APOCALYPSE", "24 : Redemption", "24: Redemption", "24 - Redemption",
        "FR", "Be", "PS: I Love You", "Che - Part One", "CHE: Part One", "IO", "IO: Last on Earth", "MA", "NO", "U-571", "F9", "AI: Artificial Intelligence", "A.I.", "E.T.", "UP", "WALL-E",
        "Se7en", "[REC]", "[REC] 2", "(500) Days of Summer", "(Un)known", "(It) Alpha", "En - Alpha", "Fr: Alpha", "FR Alpha", "FR-Alpha", "Alpha - FR", "Alpha: Beta", "Alpha (FR)", "Alpha | Beta",
        "2012", "300: Rise", "", " ", "-", "|", "| |",
    )

    @Test
    fun theTitleAfterALabelIsWholeInItsTurn() {
        assertShown("IT", "|FR| IT", "FR - IT", "[FR] IT")
        assertShown("It - Chapter Two", "|FR| It - Chapter Two")
        assertShown("24: Redemption", "FR: 24: Redemption")
        assertShown("X-Men", "|EN| X-Men", "EN - X-Men")
        assertShown("(500) Days of Summer", "(EN) (500) Days of Summer")
        assertShown("M", "(DE) M")
    }

    @Test
    fun aNameWithNothingElseIsShownAsDelivered() = assertWhole("|FR|", "|FR| ", "FR|", "FR -", "FR:", "[FR]", "(FR)", "|FR| -", "[FR] (…)")

    @Test
    fun otherWritingsAreRead() {
        assertShown("Été à Paris", "|FR| Été à Paris", "FR - Été à Paris")
        assertShown("Ночь", "|RU| Ночь", "RU - Ночь", "[RU] Ночь")
        assertShown("ليل", "|AR| ليل", "AR: ليل")
        assertWhole("Ночь", "ليل")
    }

    @Test
    fun aTextTooLongForATitleIsLeft() = assertWhole("|FR| " + "Alpha ".repeat(100))

    private fun assertSortedBy(key: String, vararg names: String) = names.forEach { assertEquals(key, MovieTitles.sortKey(it), it) }

    @Test
    fun aTitleIsSortedByWhatIsShownOfItWithoutItsAccentsNorItsCase() {
        assertSortedBy("avatar", "Avatar", "AVATAR", "|FR| Avatar", "FR - Avatar", "[FR][VOSTFR] Avatar", "|FR| « Avatar")
        assertSortedBy("ete a paris", "Été à Paris", "ÉTÉ À PARIS", "|FR| Été à Paris", "E\u0301te\u0301 a\u0300 Paris")
        assertSortedBy("oeuvre", "Œuvre", "œuvre", "|FR| Œuvre")
        assertSortedBy("strasse", "Straße")
        assertSortedBy("it - chapter two", "|FR| It - Chapter Two")
    }

    @Test
    fun whatComesBeforeItsFirstLetterOrDigitDoesNotCountAndAnArticleDoes() {
        assertSortedBy("500) days of summer", "(500) Days of Summer")
        assertSortedBy("rec] 2", "[REC] 2")
        assertSortedBy("alpha", "...Alpha", "  Alpha", "¡Alpha", "#Alpha", "« Alpha")
        assertSortedBy("le pacte", "Le Pacte")
        assertSortedBy("the alpha", "The Alpha")
        assertSortedBy("l'ete", "L'Été")
    }

    @Test
    fun aTitleWithNeitherLetterNorDigitIsSortedByItsNameAsDelivered() {
        for (name in listOf("...", "", " ", "|", "| |", "?!")) assertSortedBy(name, name)
        assertSortedBy("fr|", "|FR|")
    }

    @Test
    fun otherWritingsAreSortedByTheirOwnLetters() {
        assertSortedBy("ночь", "Ночь", "|RU| НОЧЬ")
        assertSortedBy("ليل", "ليل", "AR: ليل")
        assertSortedBy("七人の侍", "七人の侍", "|JP| 七人の侍")
    }
}
