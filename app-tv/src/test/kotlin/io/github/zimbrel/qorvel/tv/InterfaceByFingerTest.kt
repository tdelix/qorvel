package io.github.zimbrel.qorvel.tv

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.InterfaceChoices
import io.github.zimbrel.qorvel.core.device.InterfaceSetting
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.tv.profiles.PIN_FIELD_TAG
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The TV chosen on a phone or a tablet hears no finger: a touch of the screen offers the way back, which a finger can take. */
class InterfaceByFingerTest : ProfilesAppTest() {
    private val chosen = CopyOnWriteArrayList<AppInterface?>()

    private fun start(setting: InterfaceSetting? = InterfaceSetting(chosen = AppInterface.TV, automatic = AppInterface.TOUCH)) {
        app.interfaces = setting?.let {
            object : InterfaceChoices {
                override val setting = MutableStateFlow(it)
                override suspend fun choose(wanted: AppInterface?) = chosen.add(wanted)
            }
        }
        graph = app.start()
        showPortal()
    }

    /** As the system gives it to the window: anywhere, on nothing in particular. */
    private fun touchTheScreen(tool: Int = MotionEvent.TOOL_TYPE_FINGER, source: Int = InputDevice.SOURCE_TOUCHSCREEN, end: Int = MotionEvent.ACTION_UP) {
        val at = SystemClock.uptimeMillis()
        val pointers = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = tool })
        val places = arrayOf(MotionEvent.PointerCoords().apply { x = 700f; y = 300f; pressure = 1f; size = 1f })
        compose.runOnIdle {
            listOf(MotionEvent.ACTION_DOWN to at, end to at + 50).forEach { (action, time) ->
                window().callback.dispatchTouchEvent(MotionEvent.obtain(at, time, action, 1, pointers, places, 0, 0, 1f, 1f, 0, 0, source, 0))
            }
        }
        compose.waitForIdle()
    }

    private fun isOffered() = compose.onAllNodes(hasText(GO_BACK)).fetchSemanticsNodes().isNotEmpty()

    private fun touchButton(text: String) {
        compose.onNode(hasText(text) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
    }

    private fun giveByFinger(pin: String) {
        compose.onNode(hasTestTag(PIN_FIELD_TAG)).performTextReplacement(pin)
        touchButton("Valider")
    }

    @Test
    fun aTouchOffersTheWayBackAndAFingerTakesIt() {
        start()
        touchTheScreen()
        await(GO_BACK)
        awaitFocus("Annuler")
        assertEquals("nothing by itself", emptyList<AppInterface?>(), chosen)
        touchButton(GO_BACK)
        compose.waitUntil(HANG_GUARD_MS) { chosen.toList() == listOf(AppInterface.TOUCH) }
    }

    @Test
    fun aFingerRefusesItTooAndTheScreenIsAsItWas() {
        start()
        touchTheScreen()
        await(GO_BACK)
        touchButton("Annuler")
        awaitNoDialog()
        awaitCursor("Delta")
        assertEquals(emptyList<AppInterface?>(), chosen)
        touchTheScreen()
        await(GO_BACK)
    }

    /** The remote, a mouse, and the gesture that goes back, which the system takes from the app on its way. */
    @Test
    fun nothingElseThanAFingerOffersIt() {
        start()
        press(Remote.DOWN, Remote.UP)
        touchTheScreen(MotionEvent.TOOL_TYPE_MOUSE, InputDevice.SOURCE_MOUSE)
        touchTheScreen(end = MotionEvent.ACTION_CANCEL)
        assertTrue(!isOffered())
    }

    @Test
    fun aTvOffersNothing() {
        start(InterfaceSetting(chosen = null, automatic = AppInterface.TV))
        touchTheScreen()
        assertTrue(!isOffered())
    }

    /** Chosen in so many words, on a TV. */
    @Test
    fun aTvWhereItIsChosenOffersNothingEither() {
        start(InterfaceSetting(chosen = AppInterface.TV, automatic = AppInterface.TV))
        touchTheScreen()
        assertTrue(!isOffered())
    }

    @Test
    fun aChildGivesThePinWithAFinger() {
        start()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
        touchTheScreen()
        await(GO_BACK)
        touchButton(GO_BACK)
        awaitPin()
        giveByFinger("0000")
        await("Ce n’est pas le bon code.")
        assertEquals("nothing is written without it", emptyList<AppInterface?>(), chosen)
        touchButton("Annuler")
        awaitNoDialog()
        assertEquals(emptyList<AppInterface?>(), chosen)

        touchTheScreen()
        await(GO_BACK)
        touchButton(GO_BACK)
        awaitPin()
        giveByFinger(CODE)
        compose.waitUntil(HANG_GUARD_MS) { chosen.toList() == listOf(AppInterface.TOUCH) }
    }

    /** Nobody said who watches yet: whoever touches the screen may be the child. */
    @Test
    fun whileItIsAskedWhoWatchesAnAdultGivesItsPinToo() {
        start()
        create("Léa")
        runBlocking {
            assertNotNull(graph.createPin(inUse(), Pin.of(CODE)!!).await())
            DeviceSettingStore(graph.database.await(), Clock.System).put("ask_who_watches", "on")
        }
        close()
        graph = app.start()
        show()
        await("Qui regarde ?")
        touchTheScreen()
        await(GO_BACK)
        touchButton(GO_BACK)
        awaitPin()
        assertEquals(emptyList<AppInterface?>(), chosen)
        giveByFinger(CODE)
        compose.waitUntil(HANG_GUARD_MS) { chosen.toList() == listOf(AppInterface.TOUCH) }
    }

    private companion object {
        const val GO_BACK = "Revenir à l’interface téléphone et tablette"
    }
}
