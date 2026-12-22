package io.github.zimbrel.qorvel.tv.movies

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.movies_open_failed
import io.github.zimbrel.qorvel.resources.movies_opening
import io.github.zimbrel.qorvel.resources.movies_paused
import io.github.zimbrel.qorvel.tv.PLAYER_TAG
import io.github.zimbrel.qorvel.tv.SubtitleLayer
import io.github.zimbrel.qorvel.tv.VideoPlayer
import io.github.zimbrel.qorvel.tv.device.inFront
import io.github.zimbrel.qorvel.tv.ui.inScreenMargin
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.stringResource

/**
 * [movie] on the whole screen, from [startMs]. OK pauses and plays, and asks again after a failure; Back and the end of the movie are
 * [onClose]. Behind the app, the engine stops and its connection with it: in front again, the movie starts from where it stopped.
 */
@Composable
internal fun MoviePlayerScreen(source: MoviePlayerSource, movie: MovieEntry, startMs: Long, onClose: () -> Unit) {
    val context = LocalContext.current
    val engine = remember { source.engine(context) }
    DisposableEffect(engine) { onDispose { engine.release() } }
    LaunchedEffect(engine) { source.trackLanguages.collect { engine.setPreferredLanguages(it.audio, it.subtitles) } }
    var attempt by remember { mutableIntStateOf(0) }
    val playback = remember(engine, movie, attempt) { MoviePlayback(engine, source, movie, startMs) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(playback, lifecycle) {
        lifecycle.inFront().collectLatest { inFront -> if (inFront) playback.run() else engine.stop() }
    }
    val state by playback.state.collectAsState()
    val currentClose by rememberUpdatedState(onClose)
    LaunchedEffect(state) { if (state == MovieScreenState.ENDED) currentClose() }
    BackHandler { currentClose() }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    Box(
        Modifier.fillMaxSize().background(Color.Black).testTag(PLAYER_TAG).focusRequester(focus).focusable()
            .onPreviewKeyEvent { event ->
                val isPress = event.type == KeyEventType.KeyDown && (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.MediaPlayPause)
                if (isPress) {
                    if (state == MovieScreenState.FAILED) attempt++ else playback.toggle()
                }
                isPress
            },
        Alignment.Center,
    ) {
        VideoPlayer(engine, keepScreenOn = state != MovieScreenState.PAUSED, Modifier.fillMaxSize()) { picture ->
            SubtitleLayer(engine, raisedBy = 0.dp, picture.inScreenMargin())
        }
        val sign = when (state) {
            MovieScreenState.OPENING -> Res.string.movies_opening
            MovieScreenState.PAUSED -> Res.string.movies_paused
            MovieScreenState.FAILED -> Res.string.movies_open_failed
            else -> null
        }
        if (sign != null) WithBoundedText {
            Text(
                stringResource(sign), Modifier.padding(40.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag(MOVIE_SIGN_TAG),
                color = CadranColors.Text, style = cadranText(20.sp),
            )
        }
    }
}

internal const val MOVIE_SIGN_TAG = "movie-sign"
