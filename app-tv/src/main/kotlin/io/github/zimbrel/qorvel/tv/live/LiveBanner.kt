package io.github.zimbrel.qorvel.tv.live

import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.epg.MarqueeTimeline
import io.github.zimbrel.qorvel.core.epg.remainingShare
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_arrows_hint
import io.github.zimbrel.qorvel.resources.live_banner_open_hint
import io.github.zimbrel.qorvel.resources.live_choose_hint
import io.github.zimbrel.qorvel.resources.live_qualities_hint
import io.github.zimbrel.qorvel.resources.live_details_line
import io.github.zimbrel.qorvel.resources.live_quality_line
import io.github.zimbrel.qorvel.resources.live_quality_unmarked
import io.github.zimbrel.qorvel.resources.live_remaining
import io.github.zimbrel.qorvel.resources.live_since
import io.github.zimbrel.qorvel.tv.logo.LogoFallback
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.rememberMinute
import io.github.zimbrel.qorvel.tv.ui.text.countryName
import io.github.zimbrel.qorvel.tv.ui.text.themeName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.MAX_FONT_SCALE
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/** What the banner says of a channel, the time apart. [onAir] is null until the guide has answered. */
data class LiveBannerContent(
    val channel: EffectiveChannel,
    /** Whether the profile wants the numbers of the channels shown. */
    val showsNumbers: Boolean,
    val onAir: OnAir? = null,
    val stream: StreamInfo? = null,
    val picture: VideoSize? = null,
    /** The programme of the past that plays: it is told instead of [onAir], which is not what plays. */
    val replay: LiveReplay? = null,
    /** The quality of the line that plays, null for its own. */
    val variant: Channel? = null,
    /** The sounds and the subtitles of the stream, and those that play. */
    val tracks: List<PlaybackTrack> = emptyList(),
    val playing: Map<TrackKind, PlaybackTrack> = emptyMap(),
    /** What can play for the line. */
    val offered: OfferedQualities = OfferedQualities(channel.variants),
)

/** The logo of the channel of a banner: being looked for, there, or not to be had. */
sealed interface BannerLogo {
    data object Pending : BannerLogo

    data object None : BannerLogo

    class Shown(val picture: ImageBitmap) : BannerLogo
}

/**
 * The banner of the live screen: the channel, what it shows and what follows, the same over the live and over a replay. It reads the
 * minute of [now], or how much of the replay was [played], when it draws its ring, and composes again when the minute changes only.
 * Closed, it keeps to a line of each text, a title too long for its own moving once to show its end; [open], it says them whole, and
 * shows what acts in it, [row], [onItem] being what one of them does.
 *
 * Without a programme, the channel takes its place.
 */
@Composable
fun LiveBanner(
    content: LiveBannerContent,
    now: State<Instant>,
    level: RenderLevel,
    modifier: Modifier = Modifier,
    played: () -> Duration = { Duration.ZERO },
    logo: BannerLogo = BannerLogo.None,
    open: Boolean = false,
    row: BannerRow<BannerItem> = BannerRow(emptyList()),
    onItem: (BannerItem) -> Unit = {},
    onSummaryCut: (Boolean) -> Unit = {},
) {
    val accent = MaterialTheme.colorScheme.primary
    // Beyond its bound, the text would leave the banner, which keeps off the picture.
    WithBoundedText { scale ->
        val height = BANNER_HEIGHT * scale
        val shape = RoundedCornerShape(topStart = height / 2, bottomStart = height / 2, topEnd = CadranRadius.BannerEnd, bottomEnd = CadranRadius.BannerEnd)
        // Opened, as high as its texts, which are told as it comes.
        val size = if (open) {
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }.heightIn(min = height).height(IntrinsicSize.Min).padding(top = 7.dp, bottom = 8.dp)
        } else {
            Modifier.height(height)
        }
        Row(
            modifier
                .fillMaxWidth()
                .testTag(if (open) OPEN_BANNER_TAG else BANNER_TAG)
                .background(CadranColors.Banner, shape)
                .border(1.dp, accent, shape)
                .then(size)
                .padding(start = (BANNER_HEIGHT - DIAL_SIZE) / 2),
            verticalAlignment = if (open) Alignment.Top else Alignment.CenterVertically,
        ) {
            val minute = rememberMinute(now)
            val replay = content.replay
            Dial(content, logo, level, accent, if (open) Modifier.padding(top = 1.dp) else Modifier) {
                if (replay == null) content.onAir?.current?.let { remainingShare(it.start, it.stop, minute.value) } else 1f - replay.progress(played())
            }
            ChannelMark(content, logo, Modifier.padding(start = 9.dp, top = if (open) 5.dp else 0.dp))
            val middle = Modifier.weight(1f).padding(horizontal = 16.dp)
            if (replay == null) Programme(content, now, open, row, onItem, onSummaryCut, middle) else ReplayedProgramme(content.channel, replay, open, row, middle)
            StreamPictograms(content, scale, if (open) row else BannerRow(emptyList()), onItem, Modifier.padding(end = 14.dp, top = if (open) 4.dp else 0.dp))
            WhatFollows(content, minute, accent, open)
        }
    }
}

/**
 * The number of the channel, or its [logo] where the profile wants no number, in a ring of the time its programme has left, which empties
 * as it goes; the track alone without its end.
 */
@Composable
private fun Dial(content: LiveBannerContent, logo: BannerLogo, level: RenderLevel, accent: Color, modifier: Modifier, left: () -> Float?) {
    Box(
        modifier.size(DIAL_SIZE).drawBehind {
            val radius = RING_RADIUS.toPx()
            val stroke = RING_WIDTH.toPx()
            drawCircle(CadranColors.DialFace, radius)
            drawCircle(CadranColors.Hairline, radius, style = Stroke(stroke))
            left()?.let { drawLeft(it, radius, stroke, accent) }
            if (level != RenderLevel.LIGHT) drawTicks(accent, radius)
        },
        contentAlignment = Alignment.Center,
    ) {
        if (content.showsNumbers) DialNumber(content.channel.number.toString()) else DialLogo(content, logo)
    }
}

@Composable
private fun DialNumber(number: String) {
    // Part of the dial: it keeps to its ring, whatever the text size of the device.
    val size = with(LocalDensity.current) {
        when (number.length) {
            in 0..3 -> 24.dp
            4 -> 16.dp
            else -> 13.dp
        }.toSp()
    }
    Text(number, color = CadranColors.Text, style = cadranTitle(size).copy(fontWeight = FontWeight.ExtraBold), maxLines = 1, softWrap = false)
}

/**
 * Whole in the ring; its initials for one the channel does not have, nothing for one still looked for. The name is read with it, and in its
 * place while it is on its way, unless it is written.
 */
@Composable
private fun DialLogo(content: LiveBannerContent, logo: BannerLogo) {
    val name = content.channel.name
    val said = name.takeUnless { nameIsTitle(content) }
    when (logo) {
        is BannerLogo.Shown -> Image(
            logo.picture,
            contentDescription = said,
            Modifier.size(DIAL_LOGO_SIZE).drawBehind { drawCircle(CadranColors.DialLogoFace, DIAL_LOGO_FACE_RADIUS.toPx()) }.testTag(BANNER_LOGO_TAG),
        )
        BannerLogo.Pending -> Awaited(said, DIAL_LOGO_SIZE)
        BannerLogo.None -> Box(Modifier.clearAndSetSemantics {}) { LogoFallback(name, number = null, DIAL_LOGO_SIZE) }
    }
}

/** The room of a logo still on its way, where the name is [said]. */
@Composable
private fun Awaited(said: String?, size: Dp, modifier: Modifier = Modifier) =
    Spacer(modifier.size(size).then(if (said == null) Modifier else Modifier.semantics { contentDescription = said }))

/** From now, a dot, to the end at the top, clockwise in every language: a dial turns one way. */
private fun DrawScope.drawLeft(left: Float, radius: Float, stroke: Float, accent: Color) {
    val aired = 1f - left
    if (left > 0f) {
        drawArc(
            accent,
            startAngle = -90f + 360f * aired,
            sweepAngle = 360f * left,
            useCenter = false,
            topLeft = Offset(center.x - radius, center.y - radius),
            size = Size(radius * 2, radius * 2),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
    val angle = 2 * Math.PI * aired
    val dot = Offset(center.x + radius * sin(angle).toFloat(), center.y - radius * cos(angle).toFloat())
    drawCircle(CadranColors.Text, stroke * 0.95f, dot)
    drawCircle(CadranColors.DialFace, stroke * 0.95f, dot, style = Stroke(stroke * 0.35f))
}

private fun DrawScope.drawTicks(accent: Color, radius: Float) = repeat(TICKS) { tick ->
    rotate(tick * 360f / TICKS) {
        val length = (if (tick % LONG_TICK_EVERY == 0) LONG_TICK else SHORT_TICK).toPx()
        val top = center.y - radius - TICKS_OFF.toPx()
        drawLine(accent, Offset(center.x, top), Offset(center.x, top + length), strokeWidth = 1.dp.toPx(), alpha = 0.6f)
    }
}

/**
 * Beside the dial, the logo of the channel, unless the dial has it; its name without one, but where the name already stands for the title.
 * A logo the dial has, or waits for, leaves the room to the title: nothing moves when it comes.
 */
@Composable
private fun ChannelMark(content: LiveBannerContent, logo: BannerLogo, modifier: Modifier) {
    val name = content.channel.name
    when (logo) {
        is BannerLogo.Shown -> if (content.showsNumbers) Image(logo.picture, contentDescription = name, modifier.size(LOGO_SIZE).testTag(BANNER_LOGO_TAG))
        BannerLogo.Pending -> if (content.showsNumbers) Awaited(name.takeUnless { nameIsTitle(content) }, LOGO_SIZE, modifier)
        BannerLogo.None -> if (!nameIsTitle(content)) {
            Text(
                name.uppercase(LocalConfiguration.current.locales[0]),
                modifier.widthIn(max = NAME_WIDTH),
                color = MaterialTheme.colorScheme.primary,
                style = cadranText(12.sp).copy(letterSpacing = 0.1.em, lineHeight = 1.25.em),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Whether the name of the channel takes the place of the title, which the guide does not give. Until the guide answers, the name is where
 * it will stay if there is a programme, beside the dial.
 */
private fun nameIsTitle(content: LiveBannerContent): Boolean =
    if (content.replay != null) content.replay.title == null else content.onAir != null && content.onAir.current?.title == null

@Composable
private fun Programme(
    content: LiveBannerContent,
    now: State<Instant>,
    open: Boolean,
    row: BannerRow<BannerItem>,
    onItem: (BannerItem) -> Unit,
    onSummaryCut: (Boolean) -> Unit,
    modifier: Modifier,
) = Column(modifier) {
    val programme = content.onAir?.current
    val nameIsTitle = nameIsTitle(content)
    // Without a guide, the name has the room of the other lines.
    val lines = if (open) 3 else if (nameIsTitle && programme == null) 2 else 1
    BannerTitle(if (nameIsTitle) content.channel.name else programme?.title.orEmpty(), lines, moves = !open)
    val theme = themeName(content.channel.place.theme)
    val country = countryName(content.channel.place.country)
    val about = listOfNotNull(programme?.let { span(it) }, programme?.let { remaining(it, now) }, theme, country).joinToString(BANNER_SEPARATOR)
    if (about.isNotEmpty()) BannerLine(about, size = 13.sp, lines = if (open) 2 else 1)
    if (open && programme?.summary == null) SideEffect { onSummaryCut(false) }
    programme?.summary?.let { BannerLine(it, size = 13.sp, lines = if (open) 6 else 1, onCut = if (open) onSummaryCut else null) }
    if (open) {
        if (BannerItem.DETAILS in row.items) DetailsLine(isFocused = row.focused == BannerItem.DETAILS) { onItem(BannerItem.DETAILS) }
        if (BannerItem.QUALITIES in row.items) QualityLine(content, isFocused = row.focused == BannerItem.QUALITIES) { onItem(BannerItem.QUALITIES) }
        OpenHint(row)
    }
}

/**
 * The title on [lines]; on one line that does not hold it, it [moves] once, a while after it shows, to its end and back. Only how far it
 * has moved changes as it goes, read when drawing: nothing is composed nor measured again meanwhile. Not where the device has no
 * animations.
 */
@Composable
internal fun BannerTitle(text: String, lines: Int, moves: Boolean) {
    val style = cadranTitle(TITLE_SIZE).copy(fontWeight = FontWeight.ExtraBold, lineHeight = 1.05.em)
    if (lines > 1 || !moves || !animates()) {
        Text(text, color = CadranColors.Text, style = style, maxLines = lines, overflow = TextOverflow.Ellipsis)
        return
    }
    val density = LocalDensity.current.density
    val backwards = LocalLayoutDirection.current == LayoutDirection.Rtl
    // In pixels: what the line lacks for the whole title.
    var lacking by remember(text) { mutableFloatStateOf(0f) }
    var moving by remember(text) { mutableStateOf(false) }
    val moved = remember(text) { mutableFloatStateOf(0f) }
    LaunchedEffect(text, lacking > 0f) {
        if (lacking <= 0f) return@LaunchedEffect
        val timeline = MarqueeTimeline(distance = lacking / density)
        delay(timeline.wait)
        moving = true
        val first = withFrameNanos { it }
        do {
            val elapsed = timeline.wait + (withFrameNanos { it } - first).nanoseconds
            moved.floatValue = timeline.offsetAt(elapsed) * density
        } while (elapsed < timeline.arrival)
        moved.floatValue = lacking
        delay(timeline.hold)
        moved.floatValue = 0f
        moving = false
    }
    Box(Modifier.fillMaxWidth().clipToBounds()) {
        Text(
            text,
            (if (moving) Modifier.wrapContentWidth(Alignment.Start, unbounded = true) else Modifier)
                .graphicsLayer { translationX = if (backwards) moved.floatValue else -moved.floatValue },
            color = CadranColors.Text,
            style = style,
            maxLines = 1,
            softWrap = false,
            overflow = if (moving) TextOverflow.Clip else TextOverflow.Ellipsis,
            onTextLayout = { layout -> if (!moving) lacking = (layout.multiParagraph.intrinsics.maxIntrinsicWidth - layout.size.width).coerceAtLeast(0f) },
        )
    }
}

/** Whether the device draws animations: they may be turned off in its settings, for those whom movement troubles. */
@Composable
private fun animates(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f }
}

/** The line that lists the qualities of the line, with the mark of the one playing: read as an action, framed by the accent under the remote. */
@Composable
private fun QualityLine(content: LiveBannerContent, isFocused: Boolean, onQualities: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val variants = content.offered.qualities
    val played = variants.indexOfFirst { it.channel == content.variant }.coerceAtLeast(0)
    val mark = qualityNames(variants, stringResource(Res.string.live_quality_unmarked))[played]
        .let { name -> content.offered.sourceOf(variants[played])?.let { "$name ($it)" } ?: name }
    val said = stringResource(Res.string.live_quality_line, mark)
    val text = remember(said, mark, accent) { marked(said, mark, accent) }
    val shape = RoundedCornerShape(5.dp)
    Row(
        Modifier
            .padding(top = 5.dp)
            .background(CadranColors.SurfaceActive, shape)
            .border(1.5.dp, if (isFocused) accent else CadranColors.TagBorder, shape)
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .testTag(QUALITY_LINE_TAG)
            .semantics(mergeDescendants = true) { button(isFocused, onQualities) },
        Arrangement.spacedBy(6.dp),
        Alignment.CenterVertically,
    ) {
        Text(text, color = CadranColors.Text, style = bannerLineStyle(13.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Pointer(accent)
    }
}

private fun marked(said: String, mark: String, accent: Color): AnnotatedString = buildAnnotatedString {
    val at = said.lastIndexOf(mark).takeIf { mark.isNotEmpty() && it >= 0 }
    if (at == null) {
        append(said)
    } else {
        append(said.substring(0, at))
        withStyle(SpanStyle(color = accent, fontWeight = FontWeight.ExtraBold)) { append(mark) }
        append(said.substring(at + mark.length))
    }
}

/** A small triangle towards the end of the line, where the list opens. */
@Composable
private fun Pointer(color: Color) {
    val backwards = LocalLayoutDirection.current == LayoutDirection.Rtl
    Spacer(
        Modifier.size(7.dp).drawBehind {
            val start = if (backwards) size.width else 0f
            val end = size.width - start
            drawPath(
                Path().apply {
                    moveTo(start, 0f)
                    lineTo(end, size.height / 2)
                    lineTo(start, size.height)
                    close()
                },
                color,
            )
        },
    )
}

/** Read as a button, [does] being what it does; the remote is on it when [isFocused]. */
internal fun SemanticsPropertyReceiver.button(isFocused: Boolean, does: () -> Unit) {
    role = Role.Button
    selected = isFocused
    // The remote is not on it for the system, which would then say it.
    if (isFocused) liveRegion = LiveRegionMode.Polite
    onClick {
        does()
        true
    }
}

/** What OK and the arrows do in the banner opened in full, with what acts in its [row], and how it is closed. */
@Composable
internal fun OpenHint(row: BannerRow<BannerItem>) {
    val choose = if (row.items == listOf(BannerItem.QUALITIES)) Res.string.live_qualities_hint else Res.string.live_choose_hint
    val hint = listOfNotNull(
        stringResource(choose).takeIf { row.items.isNotEmpty() }, stringResource(Res.string.live_arrows_hint).takeIf { row.items.size > 1 },
        stringResource(Res.string.live_banner_open_hint),
    )
    Text(
        hint.joinToString(BANNER_SEPARATOR),
        Modifier.padding(top = 4.dp),
        color = CadranColors.TextSecondary,
        style = bannerLineStyle(11.5.sp),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun bannerLineStyle(size: TextUnit): TextStyle = cadranText(size).copy(lineHeight = 1.3.em)

@Composable
private fun BannerLine(line: String, size: TextUnit, lines: Int, onCut: ((Boolean) -> Unit)? = null) {
    Spacer(Modifier.height(1.dp))
    Text(
        line,
        color = CadranColors.TextSecondary,
        style = bannerLineStyle(size),
        maxLines = lines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = onCut?.let { say -> { say(it.hasVisualOverflow) } } ?: {},
    )
}

/** The line that opens the sheet of the programme, which says the whole of its summary: read as an action, framed by the accent under the remote. */
@Composable
private fun DetailsLine(isFocused: Boolean, onDetails: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(5.dp)
    Row(
        Modifier
            .padding(top = 5.dp)
            .background(CadranColors.SurfaceActive, shape)
            .border(1.5.dp, if (isFocused) accent else CadranColors.TagBorder, shape)
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .testTag(DETAILS_LINE_TAG)
            .semantics(mergeDescendants = true) { button(isFocused, onDetails) },
        Arrangement.spacedBy(6.dp),
        Alignment.CenterVertically,
    ) {
        Text(stringResource(Res.string.live_details_line), color = CadranColors.Text, style = bannerLineStyle(13.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Pointer(accent)
    }
}

@Composable
private fun span(programme: ShownProgramme): String {
    val formats = LocalFormats.current
    val start = formats.time(programme.start)
    val stop = programme.stop ?: return stringResource(Res.string.live_since, start)
    return "$start – ${formats.time(stop)}"
}

@Composable
private fun remaining(programme: ShownProgramme, now: State<Instant>): String? {
    val stop = programme.stop ?: return null
    val minute by rememberMinute(now)
    // The last minute too is one.
    return stringResource(Res.string.live_remaining, (stop - minute).inWholeMinutes.toInt().coerceAtLeast(1))
}

@Composable
private fun WhatFollows(content: LiveBannerContent, minute: State<Instant>, accent: Color, open: Boolean) = Column(
    Modifier
        .width(235.dp)
        .fillMaxHeight()
        .drawBehind {
            val x = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width
            drawLine(CadranColors.Hairline, Offset(x, 0f), Offset(x, size.height), strokeWidth = HAIRLINE.toPx())
        }
        .padding(start = 18.dp, end = 20.dp, top = if (open) 2.dp else 0.dp),
    verticalArrangement = if (open) Arrangement.Top else Arrangement.Center,
) {
    val formats = LocalFormats.current
    Text(formats.time(minute.value), color = CadranColors.Text, style = cadranTitle(26.sp).copy(fontWeight = FontWeight.ExtraBold, lineHeight = 1.em), maxLines = 1)
    // After a replay comes the live.
    content.onAir?.next?.takeIf { content.replay == null }?.forEach { next ->
        Row(Modifier.padding(top = 1.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(formats.time(next.start), color = accent, style = bannerLineStyle(13.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1)
            Text(next.title.orEmpty(), color = CadranColors.Text, style = bannerLineStyle(13.sp), maxLines = if (open) 4 else 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The room [LiveBanner] takes closed, its text as large as it may be. */
@Composable
internal fun bannerHeight(): Dp = BANNER_HEIGHT * LocalDensity.current.fontScale.coerceIn(1f, MAX_FONT_SCALE)

internal const val BANNER_TAG = "live-banner"
internal const val OPEN_BANNER_TAG = "live-banner-open"
internal const val QUALITY_LINE_TAG = "live-quality-line"
internal const val DETAILS_LINE_TAG = "live-details-line"
internal const val SOUND_TAG = "live-sound"
internal const val SUBTITLES_TAG = "live-subtitles"
internal const val BANNER_LOGO_TAG = "live-banner-logo"
internal const val BANNER_SEPARATOR = " · "

private val BANNER_HEIGHT = 74.dp
private val DIAL_SIZE = 64.dp
private val RING_RADIUS = 26.dp
private val RING_WIDTH = 4.5.dp
private val TICKS_OFF = 2.9.dp
private val LONG_TICK = 3.5.dp
private val SHORT_TICK = 1.75.dp
private val LOGO_SIZE = 44.dp

/** A square of that size, its corners included, is within the ring. */
private val DIAL_LOGO_SIZE = 32.dp

/** Holds that square, and leaves the face of the dial between it and the ring. */
private val DIAL_LOGO_FACE_RADIUS = 22.75.dp
private val NAME_WIDTH = 100.dp
private val TITLE_SIZE = 26.sp
private val HAIRLINE = 0.5.dp
private const val TICKS = 24
private const val LONG_TICK_EVERY = 6
