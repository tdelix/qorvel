package io.github.zimbrel.qorvel.ui.movies

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.ui.BackLabel
import io.github.zimbrel.qorvel.ui.BackStep
import io.github.zimbrel.qorvel.ui.HeightClass
import io.github.zimbrel.qorvel.ui.live.TracksMenu
import io.github.zimbrel.qorvel.ui.live.rememberTracksMenu
import io.github.zimbrel.qorvel.ui.rememberWindowSizeClass

/**
 * The sheet of a title around what plays of it in [session], null while nothing does: the way back over [content], which places the picture it
 * is given, null then too; or that picture alone, where the viewer or the window wants it so.
 */
@Composable
internal fun PlayingFrame(
    playing: MoviePlaying, session: MovieSession?, onClose: () -> Unit, modifier: Modifier, content: @Composable ColumnScope.(picture: (@Composable (Modifier) -> Unit)?, tracks: TracksMenu) -> Unit,
) {
    val isWhole = isMovieWhole(session)
    val isWanted = session?.fullscreen?.collectAsState()?.value == true
    BackStep(session != null, playing.close)
    val size = rememberWindowSizeClass()
    // In a window without the height for anything else, the whole picture has nothing to go back to.
    val canLeaveWhole = isWanted && size.height != HeightClass.SHORT
    BackStep(canLeaveWhole) { session?.showWhole(false) }
    val drawVideo by rememberUpdatedState(playing.video)
    val isAlone by rememberUpdatedState(playing.pictureAlone)
    // Moved with the layout, never made again: the surface of the engine is bound once, whatever the size or the turn of the window.
    val picture = remember(session) {
        session?.let { its ->
            movableContentOf { m: Modifier ->
                Box(m.background(Color.Black).pointerInput(its) { detectTapGestures { its.showControls(!its.controls.value) } }) {
                    drawVideo(Modifier.fillMaxSize())
                    MovieNotice(its, isAlone)
                }
            }
        }
    }
    val tracks = rememberTracksMenu(session, session?.movie, isReachable = !playing.pictureAlone)
    if (session != null && picture != null && (isWhole || playing.pictureAlone)) {
        val onBack = { if (canLeaveWhole) session.showWhole(false) else playing.close() }
        return WholePicture(session, playing.pictureAlone, tracks, picture, onBack, modifier.movieKeys(session))
    }
    val keys = if (session == null) modifier else modifier.movieKeys(session)
    Column(keys.fillMaxSize()) {
        Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { if (session == null) onClose() else playing.close() }.padding(horizontal = 16.dp), Alignment.Center) { BackLabel() }
        content(picture, tracks)
    }
}
