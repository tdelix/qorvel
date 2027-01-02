package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.app_back
import org.jetbrains.compose.resources.stringResource

/**
 * The signs of the controls, drawn by the app on a grid of 24: a character standing for one is missing from the fonts of some devices.
 * [BACK], [NEXT], [LIST] and [GUIDE] turn with the way of reading.
 */
internal enum class Sign(internal val image: ImageVector) {
    BACK(drawn("back", isMirrored = true) { chevronLeft() }),

    /** To more of what it stands beside. */
    NEXT(drawn("next", isMirrored = true) { moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f) }),
    PLAY(drawn("play", isFilled = true) { moveTo(8f, 5f); lineTo(19f, 12f); lineTo(8f, 19f); close() }),
    PAUSE(drawn("pause", isFilled = true) { bar(6.5f); bar(14f) }),
    /** Of a group, as they come in the list: with the buttons they stand among, these turn. */
    PREVIOUS_CHANNEL(drawn("previous-channel", isMirrored = true, isFilled = true) { moveTo(19f, 5.5f); lineTo(9.5f, 12f); lineTo(19f, 18.5f); close(); edge(5.5f) }),
    NEXT_CHANNEL(drawn("next-channel", isMirrored = true, isFilled = true) { moveTo(5f, 5.5f); lineTo(14.5f, 12f); lineTo(5f, 18.5f); close(); edge(16f) }),
    FULLSCREEN(
        drawn("fullscreen") {
            moveTo(4f, 9f); verticalLineTo(4f); horizontalLineTo(9f)
            moveTo(15f, 4f); horizontalLineTo(20f); verticalLineTo(9f)
            moveTo(20f, 15f); verticalLineTo(20f); horizontalLineTo(15f)
            moveTo(9f, 20f); horizontalLineTo(4f); verticalLineTo(15f)
        },
    ),
    LEAVE_FULLSCREEN(
        drawn("leave-fullscreen") {
            moveTo(9f, 4f); verticalLineTo(9f); horizontalLineTo(4f)
            moveTo(20f, 9f); horizontalLineTo(15f); verticalLineTo(4f)
            moveTo(15f, 20f); verticalLineTo(15f); horizontalLineTo(20f)
            moveTo(4f, 15f); horizontalLineTo(9f); verticalLineTo(20f)
        },
    ),
    CLEAR(drawn("clear") { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) }),
    CLOCK(
        drawn("clock") {
            moveTo(12f, 3.5f)
            arcTo(8.5f, 8.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, 11.99f, 3.5f)
            close()
            moveTo(12f, 7.5f); verticalLineTo(12f); lineTo(15f, 14f)
        },
    ),
    OPEN(drawn("open") { moveTo(5f, 9f); lineTo(12f, 16f); lineTo(19f, 9f) }),
    CLOSE(drawn("close") { moveTo(5f, 15f); lineTo(12f, 8f); lineTo(19f, 15f) }),
    /** Time goes the same way whatever the way of reading: these two do not turn. */
    SEEK_BACK(drawn("seek-back") { moveTo(11f, 6f); lineTo(5f, 12f); lineTo(11f, 18f); moveTo(19f, 6f); lineTo(13f, 12f); lineTo(19f, 18f) }),
    SEEK_FORWARD(drawn("seek-forward") { moveTo(5f, 6f); lineTo(11f, 12f); lineTo(5f, 18f); moveTo(13f, 6f); lineTo(19f, 12f); lineTo(13f, 18f) }),
    MORE(drawn("more", isFilled = true) { dot(5f); dot(12f); dot(19f) }),
    LIST(
        drawn("list", isMirrored = true) {
            for (y in listOf(6f, 12f, 18f)) { moveTo(4f, y); lineTo(4.01f, y); moveTo(8.5f, y); horizontalLineTo(20f) }
        },
    ),
    TV(drawn("tv") { frame(6f, 17f); moveTo(9f, 20.5f); horizontalLineTo(15f) }),
    GUIDE(drawn("guide", isMirrored = true) { frame(5f, 19f); moveTo(4f, 10f); horizontalLineTo(20f); moveTo(10f, 10f); verticalLineTo(19f) }),
    MOVIES(
        drawn("movies") {
            frame(5f, 19f)
            for (x in listOf(8f, 16f)) { moveTo(x, 5f); verticalLineTo(19f) }
            for (x in listOf(4f, 16f)) { moveTo(x, 12f); horizontalLineToRelative(4f) }
        },
    ),
    /** Several of them, one behind the other. */
    SERIES(drawn("series") { frame(10.5f, 20f); moveTo(6f, 7f); horizontalLineTo(18f); moveTo(8.5f, 3.5f); horizontalLineTo(15.5f) }),
    /** The sound and the subtitles: a picture with two lines of them. */
    TRACKS(drawn("tracks") { frame(5f, 19f); moveTo(7.5f, 11.5f); horizontalLineTo(10f); moveTo(13f, 11.5f); horizontalLineTo(16.5f); moveTo(7.5f, 15.3f); horizontalLineTo(12.5f); moveTo(15.5f, 15.3f); horizontalLineTo(16.5f) }),
    SEARCH(drawn("search") { ring(10.5f, 10.5f, 6f); moveTo(15f, 15f); lineTo(20f, 20f) }),
    SETTINGS(
        drawn("settings") {
            moveTo(4f, 7.5f); horizontalLineTo(12.5f); ring(15f, 7.5f, 2.5f); moveTo(17.5f, 7.5f); horizontalLineTo(20f)
            moveTo(4f, 16.5f); horizontalLineTo(6.5f); ring(9f, 16.5f, 2.5f); moveTo(11.5f, 16.5f); horizontalLineTo(20f)
        },
    ),
    TICKED(drawn("ticked") { box(); moveTo(8f, 12.3f); lineTo(11f, 15.3f); lineTo(16.2f, 9f) }),
    SEEN(drawn("seen") { moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7f) }),
    UNTICKED(drawn("unticked") { box() }),
    FIRST(drawn("first") { moveTo(5f, 4.5f); horizontalLineTo(19f); moveTo(5f, 17f); lineTo(12f, 10f); lineTo(19f, 17f) }),
    LAST(drawn("last") { moveTo(5f, 7f); lineTo(12f, 14f); lineTo(19f, 7f); moveTo(5f, 19.5f); horizontalLineTo(19f) }),
    HANDLE(drawn("handle") { moveTo(5f, 9f); horizontalLineTo(19f); moveTo(5f, 15f); horizontalLineTo(19f) }),
    MOVE(drawn("move") { moveTo(12f, 4f); verticalLineTo(20f); moveTo(8f, 8f); lineTo(12f, 4f); lineTo(16f, 8f); moveTo(8f, 16f); lineTo(12f, 20f); lineTo(16f, 16f) }),
    HIDE(
        drawn("hide") {
            moveTo(3f, 12f); quadTo(12f, 2.5f, 21f, 12f); quadTo(12f, 21.5f, 3f, 12f); close()
            moveTo(5f, 20f); lineTo(19f, 4f)
        },
    ),
    SHOW(drawn("show") { moveTo(3f, 12f); quadTo(12f, 2.5f, 21f, 12f); quadTo(12f, 21.5f, 3f, 12f); close(); ring(12f, 12f, 2.5f) }),
    GROUP(drawn("group") { moveTo(3.5f, 6f); horizontalLineTo(9.5f); lineTo(11.5f, 8.5f); horizontalLineTo(20.5f); verticalLineTo(19f); horizontalLineTo(3.5f); close() }),
    FAVOURITE(
        drawn("favourite") {
            moveTo(12f, 3.5f); lineTo(14.6f, 9f); lineTo(20.6f, 9.8f); lineTo(16.2f, 14f); lineTo(17.3f, 20f); lineTo(12f, 17f)
            lineTo(6.7f, 20f); lineTo(7.8f, 14f); lineTo(3.4f, 9.8f); lineTo(9.4f, 9f); close()
        },
    ),
    PROFILE(drawn("profile") { ring(12f, 8f, 4f); moveTo(4.5f, 20f); quadTo(4.5f, 14.5f, 12f, 14.5f); quadTo(19.5f, 14.5f, 19.5f, 20f) }),
    APPEARANCE(drawn("appearance") { ring(12f, 12f, 8f); moveTo(12f, 4f); verticalLineTo(20f); moveTo(12f, 9f); horizontalLineTo(19f); moveTo(12f, 15f); horizontalLineTo(19f) }),
    HELP(
        drawn("help") {
            ring(12f, 12f, 8.5f)
            moveTo(9.4f, 9.8f); quadTo(9.6f, 7.4f, 12f, 7.4f); quadTo(14.6f, 7.4f, 14.6f, 9.7f); quadTo(14.6f, 11.2f, 12f, 12.6f); verticalLineTo(13.4f)
            moveTo(12f, 16.4f); lineTo(12.01f, 16.4f)
        },
    ),
    ABOUT(drawn("about") { ring(12f, 12f, 8.5f); moveTo(12f, 11f); verticalLineTo(16f); moveTo(12f, 7.8f); lineTo(12.01f, 7.8f) }),
}

/** [sign] as high as [size], which grows with the texts of the device. It says nothing: what holds it carries the words. */
@Composable
internal fun SignImage(sign: Sign, color: Color, size: TextUnit, modifier: Modifier = Modifier) =
    Image(sign.image, contentDescription = null, modifier = modifier.size(with(LocalDensity.current) { size.toDp() }), colorFilter = ColorFilter.tint(color))

/** The way back to the screen before: its sign and its word, the word alone being read aloud. */
@Composable
internal fun BackLabel(modifier: Modifier = Modifier) {
    val color = LocalUiAppColors.current.accent
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        // The grid leaves a margin around the sign: drawn over it, the sign starts where the lines under it do.
        SignImage(Sign.BACK, color, 20.sp, Modifier.offset(x = (-5).dp))
        BasicText(
            stringResource(Res.string.app_back),
            style = TextStyle(color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = LocalUiAppFont.current),
            modifier = Modifier.offset(x = (-3).dp),
        )
    }
}

private const val GRID = 24f
private const val LINE = 2.2f

private fun drawn(name: String, isMirrored: Boolean = false, isFilled: Boolean = false, draw: PathBuilder.() -> Unit): ImageVector {
    val ink = SolidColor(Color.White)
    return ImageVector.Builder(name, GRID.dp, GRID.dp, GRID, GRID, autoMirror = isMirrored).path(
        fill = ink.takeIf { isFilled },
        stroke = ink.takeIf { !isFilled },
        strokeLineWidth = LINE,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = draw,
    ).build()
}

private fun PathBuilder.chevronLeft() {
    moveTo(15f, 5f)
    lineTo(8f, 12f)
    lineTo(15f, 19f)
}

/** A box as wide as the grid allows, from the height [top] to [bottom]. */
private fun PathBuilder.frame(top: Float, bottom: Float) {
    moveTo(4f, top)
    horizontalLineTo(20f)
    verticalLineTo(bottom)
    horizontalLineTo(4f)
    close()
}

private fun PathBuilder.ring(x: Float, y: Float, radius: Float) {
    moveTo(x - radius, y)
    arcToRelative(radius, radius, 0f, isMoreThanHalf = true, isPositiveArc = true, radius * 2, 0f)
    arcToRelative(radius, radius, 0f, isMoreThanHalf = true, isPositiveArc = true, -radius * 2, 0f)
    close()
}

/** A dot at the height [y], in the middle. */
private fun PathBuilder.dot(y: Float) {
    moveTo(10.3f, y)
    arcToRelative(1.7f, 1.7f, 0f, isMoreThanHalf = true, isPositiveArc = true, 3.4f, 0f)
    arcToRelative(1.7f, 1.7f, 0f, isMoreThanHalf = true, isPositiveArc = true, -3.4f, 0f)
    close()
}

private fun PathBuilder.box() {
    moveTo(5f, 4f); horizontalLineTo(19f); quadTo(20f, 4f, 20f, 5f); verticalLineTo(19f); quadTo(20f, 20f, 19f, 20f)
    horizontalLineTo(5f); quadTo(4f, 20f, 4f, 19f); verticalLineTo(5f); quadTo(4f, 4f, 5f, 4f); close()
}

/** Where a channel ends. */
private fun PathBuilder.edge(left: Float) {
    moveTo(left, 5.5f)
    horizontalLineToRelative(2.5f)
    verticalLineToRelative(13f)
    horizontalLineToRelative(-2.5f)
    close()
}

private fun PathBuilder.bar(left: Float) {
    moveTo(left, 5f)
    horizontalLineToRelative(3.5f)
    verticalLineToRelative(14f)
    horizontalLineToRelative(-3.5f)
    close()
}
