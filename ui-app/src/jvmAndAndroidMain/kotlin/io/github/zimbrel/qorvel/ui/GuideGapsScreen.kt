package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.db.GuideGaps
import io.github.zimbrel.qorvel.core.db.GuideOffer
import io.github.zimbrel.qorvel.core.epg.lookingLike
import io.github.zimbrel.qorvel.core.epg.named
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.GuideChannel
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.app_choose
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.guide_choice_filter
import io.github.zimbrel.qorvel.resources.guide_choice_none
import io.github.zimbrel.qorvel.resources.guide_choice_original
import io.github.zimbrel.qorvel.resources.guide_choice_title
import io.github.zimbrel.qorvel.resources.guide_gaps_about
import io.github.zimbrel.qorvel.resources.guide_gaps_chosen
import io.github.zimbrel.qorvel.resources.guide_gaps_done
import io.github.zimbrel.qorvel.resources.guide_gaps_none
import io.github.zimbrel.qorvel.resources.settings_no_guide
import io.github.zimbrel.qorvel.resources.guide_gaps_undone
import io.github.zimbrel.qorvel.resources.profiles_failed
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.profiles.rememberPinnedChanges
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** What the channels to match need of the data: those without a guide, their names, what they can be given, and the choice. */
class GuideGapsSource(
    val gaps: kotlinx.coroutines.flow.Flow<GuideGaps>,
    val names: suspend (sourceId: String) -> Map<String, Pair<String, Int?>>,
    val offers: suspend (sourceId: String) -> List<GuideOffer>,
    val choose: (Channel, GuideChannel?, PinPass?) -> Deferred<SettingEnd>,
) {
    constructor(data: AppData) : this(data.guideGaps(), data::channelNames, data::guideOffers, data::chooseGuide)
}

/**
 * The channels QorveL found no guide for with certainty, and those the user gave one: touching one chooses its guide among those of
 * the guides of its source. The choice is the household's, as on the TV.
 *
 * @param pass that of the child's profile in use, null for the others; [pin] asks for it where it was not given.
 */
@Composable
fun GuideGapsScreen(source: GuideGapsSource, onClose: () -> Unit, modifier: Modifier = Modifier, pass: PinPass? = null, pin: PinSource? = null) =
    GuideGapsScreenAt(source, onClose, modifier, pass, null, pin)

/** [GuideGapsScreen] opened on the choice for the channel [firstChoosing], for the tests of what comes after a touch. */
@Composable
internal fun GuideGapsScreenAt(source: GuideGapsSource, onClose: () -> Unit, modifier: Modifier, pass: PinPass?, firstChoosing: Channel?, pin: PinSource? = null) {
    val gaps by remember(source) { source.gaps }.collectAsState(null)
    var choosing by remember { mutableStateOf(firstChoosing) }
    var said by remember { mutableStateOf<String?>(null) }
    var notMade by remember { mutableStateOf(false) }
    val changes = rememberPinnedChanges(pin)
    val now = gaps
    // The names of the channels, those of each source once.
    val names by produceState<Map<String, Map<String, Pair<String, Int?>>>>(emptyMap(), now) {
        value = now?.let { g -> (g.unmatched + g.chosen.keys).map { it.sourceId }.distinct().associateWith { source.names(it) } }.orEmpty()
    }
    fun known(channel: Channel) = names[channel.sourceId]?.get(channel.key)
    fun nameOf(channel: Channel) = known(channel)?.first.orEmpty()
    val done = stringResource(Res.string.guide_gaps_done, choosing?.let(::nameOf).orEmpty())
    val undone = stringResource(Res.string.guide_gaps_undone, choosing?.let(::nameOf).orEmpty())

    // One that left the list meanwhile, hidden or for adults, is no longer named.
    val channel = choosing?.takeIf { now == null || it in now.chosen || it in now.unmatched }
    BackStep(channel != null) { choosing = null }
    if (channel != null && now != null) {
        Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GuideChoice(
                nameOf(channel), isChosen = channel in now.chosen, offers = { source.offers(channel.sourceId) },
                onChoose = { guide ->
                    choosing = null
                    notMade = false
                    changes({ given -> source.choose(channel, guide, given ?: pass) }) { end ->
                        notMade = end != SettingEnd.DONE
                        said = if (end == SettingEnd.DONE) (if (guide != null) done else undone) else null
                    }
                },
                onCancel = { choosing = null },
            )
        }
        return
    }
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BackLine(onClose)
        Heading(stringResource(Res.string.settings_no_guide))
        BasicText(stringResource(Res.string.guide_gaps_about), style = style(14, CadranColors.TextSecondary))
        if (notMade) BasicText(stringResource(Res.string.profiles_failed), style = style(15, ERROR), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
        said?.let { BasicText(it, style = style(15, CadranColors.Text), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        val items = now?.let { it.unmatched + it.chosen.keys }.orEmpty()
        if (now != null && items.isEmpty()) BasicText(stringResource(Res.string.guide_gaps_none), style = style(15, CadranColors.TextSecondary))
        val formats = LocalUiFormats.current
        // One at a time: there may be thousands.
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(items, key = { "${it.sourceId} ${it.key}" }) { item ->
                val guide = now?.chosen?.get(item)?.firstOrNull()
                val number = known(item)?.second
                Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { choosing = item }.padding(vertical = 8.dp)) {
                    BasicText(
                        listOfNotNull(number?.let { formats.number(it) }, providerName(nameOf(item))).joinToString(" "),
                        style = style(16, CadranColors.Text, FontWeight.Bold), maxLines = 1,
                    )
                    BasicText(
                        guide?.let { stringResource(Res.string.guide_gaps_chosen, providerName(it)) } ?: stringResource(Res.string.app_choose),
                        style = style(14, CadranColors.TextSecondary), maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Chooses a channel of the guides for the one called [name]: those that look like it first, or those with the words that are typed. */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.GuideChoice(name: String, isChosen: Boolean, offers: suspend () -> List<GuideOffer>, onChoose: (GuideChannel?) -> Unit, onCancel: () -> Unit) {
    val all by produceState<List<GuideOffer>?>(null) { value = offers().let { read -> withContext(Dispatchers.Default) { read.lookingLike(name) } } }
    val typed = remember { TextFieldState() }
    val text = typed.text.toString()
    val shown by produceState<List<GuideOffer>?>(null, all, text) { value = all?.let { read -> withContext(Dispatchers.Default) { read.named(text) } } }
    BackLine(onCancel)
    Heading(stringResource(Res.string.guide_choice_title, providerName(name)))
    BasicTextField(
        state = typed,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).background(CadranColors.Surface, ROUND).border(1.dp, CadranColors.Hairline, ROUND).padding(12.dp),
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = style(16, CadranColors.Text),
        cursorBrush = SolidColor(LocalUiAppColors.current.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        decorator = { inner ->
            if (text.isEmpty()) BasicText(stringResource(Res.string.guide_choice_filter), style = style(16, CadranColors.TextSecondary))
            inner()
        },
    )
    val found = shown
    if (found?.isEmpty() == true) BasicText(stringResource(Res.string.guide_choice_none), style = style(15, CadranColors.TextSecondary))
    // Told apart by their guide where there are several.
    val hosts = remember(all) { all.orEmpty().mapTo(HashSet()) { it.channel.guideId }.size > 1 }
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(found.orEmpty(), key = { "${it.channel.guideId} ${it.channel.xmltvId}" }) { offer ->
            Column(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).background(CadranColors.Surface, ROUND).border(1.dp, CadranColors.Hairline, ROUND)
                    .clickable(role = Role.Button) { onChoose(offer.channel) }.padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                BasicText(providerName(offer.names.firstOrNull() ?: offer.channel.xmltvId), style = style(16, CadranColors.Text, FontWeight.Bold), maxLines = 1)
                BasicText(listOfNotNull(offer.channel.xmltvId, offer.host?.takeIf { hosts }).joinToString(" · "), style = style(13, CadranColors.TextSecondary), maxLines = 1)
            }
        }
    }
    if (isChosen) Button(stringResource(Res.string.guide_choice_original), { onChoose(null) }, Modifier.fillMaxWidth())
    Button(stringResource(Res.string.ask_cancel), onCancel, Modifier.fillMaxWidth())
}

@Composable
private fun BackLine(onBack: () -> Unit) {
    Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.CenterStart) {
        BackLabel()
    }
}

@Composable
private fun Heading(label: String) = BasicText(label, style = style(22, CadranColors.Text, FontWeight.ExtraBold), modifier = Modifier.semantics { heading() })

@Composable
private fun Button(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.heightIn(min = 48.dp).background(LocalUiAppColors.current.accent, ROUND).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) { BasicText(label, style = style(16, CadranColors.OnAccent, FontWeight.Bold)) }
}

@Composable
private fun style(size: Int, color: Color, weight: FontWeight = FontWeight.Normal) =
    TextStyle(color = color, fontSize = size.sp, fontWeight = weight, fontFamily = LocalUiAppFont.current)

private val ROUND = RoundedCornerShape(10.dp)
private val ERROR = Color(0xFFF0686C)
