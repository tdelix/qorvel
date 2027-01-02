package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.menu_new_playlist
import io.github.zimbrel.qorvel.tv.movies.OwnLine
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.BackLabel
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.ScreenBody
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.live.MenuButton
import io.github.zimbrel.qorvel.ui.live.menuLabel
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.live.touched
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/** The favourites and the playlists [own], each with how many titles it has, then what makes another one: a touch shows one whole. */
@Composable
internal fun OwnRow(held: HeldMovies, own: List<OwnTitleList>, gestures: TitleGestures) = LazyRow(
    Modifier.padding(vertical = 8.dp), held.ownRow, PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
) {
    items(own, key = { it.line.place }) { list ->
        OwnChip(list.shownName(), titlesCounted(list.titles.size), if (list.line == OwnLine.Favourites) Sign.FAVOURITE else null, gestures.menuOf(list)) { held.openOwn(list.line) }
    }
    item(NEW) { OwnChip(stringResource(Res.string.menu_new_playlist), about = null, sign = null, onMenu = null) { gestures.make() } }
}

/** What a row knows this line by, and keeps it by when the device is turned. */
private val OwnLine.place: String get() = if (this is OwnLine.Playlist) "playlist/$id" else "favourites"

@Composable
private fun OwnChip(name: String, about: String?, sign: Sign?, onMenu: (() -> Unit)?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.heightIn(min = 56.dp).widthIn(max = WIDEST).background(CadranColors.Surface, shape).touched(onMenu, onMenu?.let { menuLabel(name) }, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        sign?.let { SignImage(it, LocalUiAppColors.current.accent, 22.sp) }
        Column {
            // What makes another one is no list: it has nothing to count, and the color of the actions.
            BasicText(name, style = text(15, if (about == null) LocalUiAppColors.current.accent else CadranColors.Text, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            about?.let { BasicText(it, style = text(12, CadranColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/**
 * The favourites or a playlist whole, under its name and the way back, each title with the name of its source where there are several [names]. It closes once it is
 * gone, or when it is not there a while after the lists were read, however long that takes: one just made, or read again, may still be on its way.
 */
@Composable
internal fun OwnPage(held: HeldMovies, line: OwnLine, gestures: TitleGestures, names: Map<String, String>) {
    val list = gestures.own?.firstOrNull { it.line == line }
    var wasThere by remember(line) { mutableStateOf(false) }
    LaunchedEffect(line, list == null, gestures.isRead) {
        if (list != null) wasThere = true
        else if (gestures.isRead) {
            if (!wasThere) delay(COMES_WITHIN)
            held.closeOwn()
        }
    }
    Row(Modifier.fillMaxWidth().padding(end = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { held.closeOwn() }.padding(horizontal = 16.dp), Alignment.Center) { BackLabel() }
        val name = list?.shownName().orEmpty()
        BasicText(name, Modifier.weight(1f).semantics { heading() }, style = text(17, CadranColors.Text, FontWeight.ExtraBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
        list?.let { gestures.menuOf(it) }?.let { MenuButton(menuLabel(name), it) }
    }
    val words = LocalTitleWords.current
    when {
        list == null -> Message { ScreenBody(stringResource(words.loading)) }
        list.titles.isEmpty() -> Message { ScreenBody(stringResource(if (list.isAway) words.ownAway else words.ownEmpty)) }
        else -> MovieGrid(list.titles, held.ownGrid, held::open, onMenu = { gestures.menuOf(it, from = line as? OwnLine.Playlist) }, names = names)
    }
}

private const val NEW = "new"
private val WIDEST = 280.dp
private val COMES_WITHIN = 2.seconds
