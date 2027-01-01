package io.github.zimbrel.qorvel.tv.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.card_lists_help
import io.github.zimbrel.qorvel.resources.categories_help_moving
import io.github.zimbrel.qorvel.resources.gesture_help_keys
import io.github.zimbrel.qorvel.resources.groups_help_entries
import io.github.zimbrel.qorvel.resources.groups_help_groups
import io.github.zimbrel.qorvel.resources.groups_help_mode
import io.github.zimbrel.qorvel.resources.groups_help_provider
import io.github.zimbrel.qorvel.resources.guide_help
import io.github.zimbrel.qorvel.resources.guide_help_groups
import io.github.zimbrel.qorvel.resources.guide_help_missing
import io.github.zimbrel.qorvel.resources.guide_help_no_programme
import io.github.zimbrel.qorvel.resources.guide_help_playlist
import io.github.zimbrel.qorvel.resources.guide_help_playlist_empty
import io.github.zimbrel.qorvel.resources.guide_help_playlist_menu
import io.github.zimbrel.qorvel.resources.hidden_items_help
import io.github.zimbrel.qorvel.resources.hidden_items_help_many
import io.github.zimbrel.qorvel.resources.list_help_all_hidden
import io.github.zimbrel.qorvel.resources.list_help_channels
import io.github.zimbrel.qorvel.resources.list_help_countries
import io.github.zimbrel.qorvel.resources.list_help_group_empty
import io.github.zimbrel.qorvel.resources.list_help_groups
import io.github.zimbrel.qorvel.resources.list_help_missing
import io.github.zimbrel.qorvel.resources.list_help_moving
import io.github.zimbrel.qorvel.resources.list_help_moving_group
import io.github.zimbrel.qorvel.resources.list_help_moving_ticked
import io.github.zimbrel.qorvel.resources.list_help_new_playlist
import io.github.zimbrel.qorvel.resources.list_help_playlist_empty
import io.github.zimbrel.qorvel.resources.list_help_programmes
import io.github.zimbrel.qorvel.resources.list_help_themes
import io.github.zimbrel.qorvel.resources.menu_help
import io.github.zimbrel.qorvel.resources.menu_hide_help
import io.github.zimbrel.qorvel.resources.movies_begun_help
import io.github.zimbrel.qorvel.resources.movies_card_help
import io.github.zimbrel.qorvel.resources.movies_category_help
import io.github.zimbrel.qorvel.resources.movies_help
import io.github.zimbrel.qorvel.resources.movies_failed_help
import io.github.zimbrel.qorvel.resources.movies_sentence_help
import io.github.zimbrel.qorvel.resources.movies_list_help
import io.github.zimbrel.qorvel.resources.rail_help
import io.github.zimbrel.qorvel.resources.search_help_channels
import io.github.zimbrel.qorvel.resources.search_help_channels_alone
import io.github.zimbrel.qorvel.resources.search_help_menu
import io.github.zimbrel.qorvel.resources.search_help_programmes
import io.github.zimbrel.qorvel.resources.search_help_programmes_alone
import io.github.zimbrel.qorvel.resources.search_help_tabs
import io.github.zimbrel.qorvel.resources.search_help_text
import io.github.zimbrel.qorvel.resources.search_help_text_alone
import io.github.zimbrel.qorvel.resources.search_help_titles
import io.github.zimbrel.qorvel.resources.search_help_titles_alone
import io.github.zimbrel.qorvel.resources.selection_help
import io.github.zimbrel.qorvel.resources.series_category_help
import io.github.zimbrel.qorvel.resources.series_help
import io.github.zimbrel.qorvel.resources.settings_colors_help
import io.github.zimbrel.qorvel.resources.settings_help
import io.github.zimbrel.qorvel.resources.settings_help_sections
import io.github.zimbrel.qorvel.resources.settings_remote_help
import io.github.zimbrel.qorvel.resources.settings_remote_help_pick
import io.github.zimbrel.qorvel.resources.short_menu_help
import io.github.zimbrel.qorvel.resources.sources_help
import io.github.zimbrel.qorvel.resources.sources_help_left
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.guide.GUIDE_INSET
import io.github.zimbrel.qorvel.tv.guide.GuideSamples
import io.github.zimbrel.qorvel.tv.guide.GuideScreen
import io.github.zimbrel.qorvel.tv.guide.guideSource
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import io.github.zimbrel.qorvel.tv.ui.theme.helpText
import org.jetbrains.compose.resources.stringResource
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the keys do is read whole at the usual size of the texts, on every screen, in each of the languages. */
@OptIn(ExperimentalTestApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class HelpLinesTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private var language by mutableStateOf("fr")

    private fun layoutOf(node: SemanticsNode): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) }
        return results.single()
    }

    private fun TextLayoutResult.isCut() = hasVisualOverflow || isLineEllipsized(lineCount - 1)

    /** In the room each kind of screen leaves: the guide has the window of the live beside it, and two lines for it. */
    @Test
    fun noneIsCut() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage(language) {
                QorvelTheme {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        (OF_THE_GUIDE.map { it to 402.dp } + OF_THE_WALLS.map { it to 560.dp } + OF_THE_OTHERS.map { it to 705.dp }).forEach { (help, room) ->
                            Text(helpWithArrows(help, back = stringResource(Res.string.search_help_menu)), Modifier.testTag(HELP).width(room), style = helpText(), maxLines = if (help in OF_THE_GUIDE) 2 else 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        for (its in TRANSLATED_LANGUAGES) {
            language = its
            compose.waitForIdle()
            val lines = compose.onAllNodes(hasTestTag(HELP)).fetchSemanticsNodes().map(::layoutOf)
            assertEquals(OF_THE_GUIDE.size + OF_THE_WALLS.size + OF_THE_OTHERS.size, lines.size)
            assertEquals("cut in $its", emptyList<String>(), lines.filter { it.isCut() }.map { it.layoutInput.text.text })
        }
    }

    /** The longest of them, beside the window of the live. */
    @Test
    fun theHelpOfTheGuideIsWholeAndLarger() {
        var help = ""
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent {
            InterfaceLanguage(language) {
                QorvelTheme {
                    help = helpWithArrows(Res.string.guide_help)
                    GuideScreen(
                        listsOf(GuideSamples.channels), ChannelRanking.COUNTRY, GuideSamples.channel(11), null, guideSource(),
                        onPlay = { _, _ -> }, onReplay = { _, _, _ -> }, onTop = {}, inset = GUIDE_INSET,
                    )
                }
            }
        }
        for (its in TRANSLATED_LANGUAGES) {
            language = its
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            val line = compose.onAllNodes(SemanticsMatcher("the help") { node -> node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text == help } }, useUnmergedTree = true)
                .fetchSemanticsNodes().map(::layoutOf).single()
            assertEquals(its, 11.5.sp, line.layoutInput.style.fontSize)
            assertEquals("cut in $its: $help", false, line.isCut())
        }
    }

    private companion object {
        const val HELP = "help"
        val OF_THE_GUIDE = listOf(
            Res.string.guide_help, Res.string.guide_help_no_programme, Res.string.guide_help_missing, Res.string.guide_help_groups,
            Res.string.guide_help_playlist, Res.string.guide_help_playlist_empty, Res.string.guide_help_playlist_menu, Res.string.list_help_new_playlist,
        )
        val OF_THE_WALLS = listOf(
            Res.string.movies_help, Res.string.movies_failed_help, Res.string.movies_sentence_help, Res.string.movies_card_help, Res.string.movies_category_help, Res.string.movies_list_help, Res.string.movies_begun_help,
            Res.string.categories_help_moving, Res.string.series_help, Res.string.series_category_help,
        )
        val OF_THE_OTHERS = listOf(
            Res.string.settings_colors_help, Res.string.settings_remote_help, Res.string.settings_remote_help_pick, Res.string.gesture_help_keys,
            Res.string.settings_help_sections, Res.string.settings_help, Res.string.short_menu_help, Res.string.rail_help, Res.string.list_help_groups,
            Res.string.list_help_countries, Res.string.list_help_themes, Res.string.list_help_group_empty, Res.string.list_help_channels,
            Res.string.list_help_all_hidden, Res.string.list_help_programmes, Res.string.list_help_moving, Res.string.list_help_moving_group,
            Res.string.list_help_moving_ticked, Res.string.list_help_playlist_empty, Res.string.list_help_missing, Res.string.selection_help,
            Res.string.menu_help, Res.string.menu_hide_help, Res.string.hidden_items_help, Res.string.hidden_items_help_many, Res.string.groups_help_mode, Res.string.groups_help_provider, Res.string.groups_help_groups,
            Res.string.groups_help_entries, Res.string.sources_help, Res.string.sources_help_left, Res.string.search_help_text,
            Res.string.search_help_text_alone, Res.string.search_help_tabs, Res.string.search_help_programmes, Res.string.search_help_programmes_alone,
            Res.string.search_help_channels, Res.string.search_help_channels_alone, Res.string.search_help_titles, Res.string.search_help_titles_alone, Res.string.card_lists_help,
        )
    }
}
