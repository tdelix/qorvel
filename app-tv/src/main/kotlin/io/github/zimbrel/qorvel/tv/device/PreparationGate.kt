package io.github.zimbrel.qorvel.tv.device

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.preparation_message
import io.github.zimbrel.qorvel.resources.preparation_title
import io.github.zimbrel.qorvel.tv.channels.BrandSign
import io.github.zimbrel.qorvel.tv.device.Preparation.Step
import io.github.zimbrel.qorvel.tv.startup.FirstScreenShown
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

/** How long the app waits to know whether the bench is due (the database opens meanwhile). */
val CHECK_LIMIT = 3.seconds

/** How long the bench may keep the app, well over its [BENCH_DURATION] for a slow first composition. */
val BENCH_LIMIT = 8.seconds

/**
 * Shows [content] once [preparation] is done; until then, the preparation screen while the bench runs, and
 * the bare background while it is not known to be due. [content] is not composed before: it can neither
 * take focus nor slow the frames measured. Back and Home keep their effect, nothing here reads a key.
 *
 * Neither step can keep the app for good: each ends at its limit, counted while the activity is in front.
 */
@Composable
internal fun PreparationGate(
    preparation: Preparation,
    measure: suspend (LazyListState) -> Double? = rememberScrollMeasure(),
    content: @Composable () -> Unit,
) {
    val step by preparation.step.collectAsState()
    if (step == Step.DONE) {
        content()
        return
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(preparation) { preparation.check() }
    LaunchedEffect(preparation, step, lifecycle) {
        lifecycle.inFront().collectLatest { inFront ->
            if (!inFront) return@collectLatest
            delay(if (step == Step.BENCH) BENCH_LIMIT else CHECK_LIMIT)
            preparation.finish()
        }
    }
    if (step == Step.BENCH) {
        FirstScreenShown()
        PreparationScreen(preparation::finish, measure)
    }
}

@Composable
private fun PreparationScreen(onResult: (Double?) -> Unit, measure: suspend (LazyListState) -> Double?) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
        FrameBench(onResult, measure = measure)
        WithBoundedText {
            val card = RoundedCornerShape(CadranRadius.Card)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .widthIn(max = 480.dp)
                    .background(MaterialTheme.colorScheme.surface, card)
                    .border(1.dp, MaterialTheme.colorScheme.border, card)
                    .padding(horizontal = 40.dp, vertical = 28.dp),
            ) {
                // Still: the frames measured behind are those of the list alone.
                BrandSign(36.dp)
                Text(
                    stringResource(Res.string.preparation_title),
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                )
                Text(
                    stringResource(Res.string.preparation_message),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
