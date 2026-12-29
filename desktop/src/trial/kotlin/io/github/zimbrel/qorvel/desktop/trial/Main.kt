package io.github.zimbrel.qorvel.desktop.trial

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.zimbrel.qorvel.desktop.picture.ComposePicture
import io.github.zimbrel.qorvel.tv.player.mpv.MpvFailedException
import io.github.zimbrel.qorvel.tv.player.mpv.MpvMissingException
import java.awt.Canvas
import java.nio.file.Path
import java.time.LocalDate
import kotlin.system.exitProcess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** `lancer.sh` runs it once for the computer, then once per engine, each in a process of its own: one that crashes leaves the others. */
fun main(arguments: Array<String>) {
    val (what, file, streams) = arguments.toList().takeIf { it.size == 3 } ?: run {
        System.err.println("Lancez plutôt lancer.sh.")
        exitProcess(64)
    }
    val report = Report(Path.of(file))
    if (what == "machine") return describe(report)
    val mode = Mode.entries.firstOrNull { it.argument == what } ?: run {
        System.err.println("Moteur inconnu. Au choix : ${Mode.entries.joinToString { it.argument }}")
        exitProcess(64)
    }
    report.title(mode.title)
    Thread.setDefaultUncaughtExceptionHandler { _, e ->
        report.line("Arrêté par une erreur : $e")
        exitProcess(70)
    }
    run(mode, report, Path.of(streams))
}

private fun describe(report: Report) {
    report.line("Essai des moteurs vidéo du PC, ${LocalDate.now()}")
    Machine.description().forEach(report::line)
    report.line("Proc. : 100 = un fil occupé, ce programme seul ; « Tout proc. » compte aussi le serveur graphique et le reste du PC.")
    report.line("Affichées : images peintes par Compose, ou comptées par le moteur dans sa fenêtre ; « - » : le moteur ne le dit pas.")
}

private fun run(mode: Mode, report: Report, folder: Path) {
    val server = StreamServer(folder)
    val picture = ComposePicture()
    val canvas = Canvas().apply { background = java.awt.Color.BLACK }
    val screen = ScreenState()
    var engine: TrialEngine? = null

    suspend fun measure() {
        try {
            // A window that shows has a number, which the engine asks for.
            while (!mode.isInCompose && !canvas.isShowing) delay(20)
            val opened = withContext(Dispatchers.IO) { TrialEngine.of(mode, picture, canvas).also { engine = it } }
            report.line("Versions : ${opened.versions}")
            val trial = Trial(opened, picture.takeIf { mode.isInCompose }, server, report)
            trial.measureAll { screen.status = "mesure de $it, ne touchez à rien" }
            report.line("Mémoire au plus : ${Machine.mostMemory()} Mo")
            screen.status = "mesures finies, à vous : répondez sous l'image"
            screen.isAsking = true
            trial.playOn()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // An engine whose library is not there fails with an error of the JVM.
            screen.status = whyNot(mode, e)
            report.line("Ne démarre pas : ${screen.status}")
            screen.isFailed = true
        }
    }

    application {
        val window = rememberWindowState(size = DpSize(1280.dp, 900.dp))
        val scope = rememberCoroutineScope()
        val measuring = remember { scope.launch { measure() } }
        val finish: () -> Unit = {
            if (!screen.isDone) {
                screen.isDone = true
                scope.launch {
                    // Nothing more is asked of the engine, which goes before the window it may draw in.
                    measuring.cancelAndJoin()
                    if (screen.isAsking) report.answers(mode, screen) else if (!screen.isFailed) report.line("Fenêtre fermée avant la fin des mesures.")
                    withContext(Dispatchers.IO) { engine?.close() }
                    exitApplication()
                }
            }
        }
        LaunchedEffect(screen.isFailed) {
            if (!screen.isFailed) return@LaunchedEffect
            // The time to read why.
            delay(6_000)
            finish()
        }
        Window(onCloseRequest = finish, state = window, title = "QorveL, essai des moteurs") {
            TrialScreen(
                mode, screen, picture, canvas,
                onFullScreen = { window.placement = if (window.placement == WindowPlacement.Fullscreen) WindowPlacement.Floating else WindowPlacement.Fullscreen },
                onDone = finish,
            )
        }
    }
    picture.close()
    server.close()
    // vlcj and AWT may keep a thread.
    exitProcess(0)
}

/** Never the message of the system, which names the folders it looked in. */
private fun whyNot(mode: Mode, e: Throwable): String = when {
    e is MpvMissingException && e.oldApi != null -> "libmpv trop ancienne (API ${e.oldApi}), il faut mpv 0.33 ou plus"
    e is MpvFailedException -> "libmpv ne démarre pas : ${e.message}"
    e is MpvMissingException -> "libmpv absente : installez-la, voir LISEZMOI.txt"
    mode == Mode.VLC_IMAGE || mode == Mode.VLC_WINDOW -> "VLC absent ou illisible (${e.javaClass.simpleName}) : installez-le, voir LISEZMOI.txt"
    else -> e.javaClass.simpleName
}

private fun Report.answers(mode: Mode, screen: ScreenState) {
    Question.entries.filter { !mode.isInCompose || !it.windowOnly }.forEach { line("${it.text} ${screen.answers[it] ?: "sans réponse"}") }
    line("Clics reçus : bandeau bleu ${screen.bannerClicks}" + if (mode.isInCompose) "" else ", bandeau orange ${screen.floatingClicks}")
}
