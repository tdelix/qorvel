package io.github.zimbrel.qorvel.desktop.trial

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogModalityType
import androidx.compose.ui.window.DialogState
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.WindowPosition
import io.github.zimbrel.qorvel.desktop.picture.ComposePicture
import io.github.zimbrel.qorvel.desktop.picture.PictureView
import java.awt.Canvas
import kotlinx.coroutines.delay

/** What is asked once the measures are done; [windowOnly]: of an engine that draws in a window of its own. */
enum class Question(val text: String, val windowOnly: Boolean = false) {
    SEEN("L'image se voit-elle ? Si elle reste noire : Non, puis « Terminer ce moteur »."),
    SMOOTH("L'image est-elle fluide, sans saccade ni déchirure ?"),
    SOUND("Le son sort-il, sans coupure ?"),
    BANNER("Le bandeau BLEU se voit-il par-dessus l'image, et compte-t-il les clics ?"),
    FLOATING("Le bandeau ORANGE se voit-il par-dessus l'image, et compte-t-il les clics ?", windowOnly = true),
    FLOATING_FOLLOWS("Déplacez la fenêtre : le bandeau orange suit-il l'image ?", windowOnly = true),
    SIZE("Changez la taille de la fenêtre : l'image suit-elle, sans clignoter ?"),
    FULL_SCREEN("Bouton « Plein écran », deux fois : l'image suit-elle, sans s'arrêter ?"),
}

class ScreenState {
    var status by mutableStateOf("Préparation…")
    var isAsking by mutableStateOf(false)
    var isDone by mutableStateOf(false)
    var isFailed by mutableStateOf(false)
    var bannerClicks by mutableStateOf(0)
    var floatingClicks by mutableStateOf(0)
    val answers = LinkedHashMap<Question, String>()
}

@Composable
fun FrameWindowScope.TrialScreen(mode: Mode, state: ScreenState, picture: ComposePicture, canvas: Canvas, onFullScreen: () -> Unit, onDone: () -> Unit) {
    Column(Modifier.fillMaxSize().background(DARK)) {
        Line("${mode.title} — ${state.status}", Modifier.padding(10.dp))
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black)) {
            if (mode.isInCompose) PictureView(picture, Modifier.fillMaxSize()) else SwingPanel(factory = { canvas }, modifier = Modifier.fillMaxSize())
            Banner("Bandeau bleu", state.bannerClicks, BLUE, Modifier.align(Alignment.BottomCenter).padding(bottom = 100.dp)) { state.bannerClicks++ }
        }
        if (state.isAsking) Questions(mode, state, onFullScreen, onDone)
    }
    if (!mode.isInCompose) FloatingBanner(canvas, state)
}

/**
 * Over the window rather than in it: the only way over what is drawn by another, if the one in the window stays under.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun FrameWindowScope.FloatingBanner(canvas: Canvas, state: ScreenState) {
    val place = remember { DialogState(size = DpSize(270.dp, 48.dp)) }
    var isPlaced by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            if (canvas.isShowing) {
                val corner = canvas.locationOnScreen
                place.position = WindowPosition((corner.x + 24).dp, (corner.y + 24).dp)
                isPlaced = true
            }
            delay(FOLLOW_MS)
        }
    }
    if (!isPlaced) return
    DialogWindow(
        onCloseRequest = {}, state = place, title = "Bandeau", decoration = WindowDecoration.Undecorated(), transparent = true, resizable = false, focusable = false,
        modalityType = FLOATING_MODALITY,
    ) {
        Banner("Bandeau orange", state.floatingClicks, ORANGE, Modifier.fillMaxSize()) { state.floatingClicks++ }
    }
}

@Composable
private fun Banner(text: String, clicks: Int, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.background(color).clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp)) { Line("$text, clics : $clicks") }
}

@Composable
private fun Questions(mode: Mode, state: ScreenState, onFullScreen: () -> Unit, onDone: () -> Unit) {
    val questions = remember(mode) { Question.entries.filter { !mode.isInCompose || !it.windowOnly } }
    var answered by remember { mutableStateOf(emptyMap<Question, String>()) }
    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        questions.forEach { question ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Line(question.text, Modifier.weight(1f))
                ANSWERS.forEach { answer ->
                    Choice(answer, answered[question] == answer) {
                        answered = answered + (question to answer)
                        state.answers[question] = answer
                    }
                }
            }
        }
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice("Plein écran", false, onFullScreen)
            Choice("Terminer ce moteur", answered.size == questions.size, onDone)
        }
    }
}

@Composable
private fun Choice(text: String, isChosen: Boolean, onClick: () -> Unit) {
    Box(Modifier.background(if (isChosen) BLUE else GREY).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp)) { Line(text) }
}

@Composable
private fun Line(text: String, modifier: Modifier = Modifier) = BasicText(text, modifier, style = TextStyle(color = Color.White, fontSize = 15.sp))

/** A dialog of any other kind takes the clicks of the window it is over. */
@OptIn(ExperimentalComposeUiApi::class)
val FLOATING_MODALITY = DialogModalityType.Modeless

private val ANSWERS = listOf("Oui", "Non", "Pas vu")
private val DARK = Color(0xFF14171C)
private val GREY = Color(0xFF3A404A)
private val BLUE = Color(0xE01F6FD0)
private val ORANGE = Color(0xE0C8691A)
private const val FOLLOW_MS = 50L
