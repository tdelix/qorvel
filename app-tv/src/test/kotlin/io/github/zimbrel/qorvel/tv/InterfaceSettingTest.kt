package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.InterfaceChoices
import io.github.zimbrel.qorvel.core.device.InterfaceSetting
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The interface of the device in the settings of the TV, with the remote alone. */
class InterfaceSettingTest : ProfilesAppTest() {
    private val chosen = CopyOnWriteArrayList<AppInterface?>()

    private fun start() {
        app.interfaces = object : InterfaceChoices {
            override val setting = MutableStateFlow(InterfaceSetting(chosen = null, automatic = AppInterface.TV))
            override suspend fun choose(wanted: AppInterface?) = chosen.add(wanted)
        }
        graph = app.start()
        showPortal()
    }

    /** The remote on the one in place. */
    private fun openInterfaces() {
        press(Remote.OK)
        awaitFocus("Automatique")
    }

    private fun toTheInterface() {
        toSection("Apparence")
        press(Remote.RIGHT)
        downTo("Interface")
        compose.onNode(isFocused() and hasText("Automatique (TV)")).assertExists()
    }

    @Test
    fun theOneInPlaceIsNotAskedForAndAnotherOneIs() {
        start()
        openSettings()
        toTheInterface()
        openInterfaces()
        press(Remote.OK)
        awaitNoDialog()
        assertEquals(emptyList<AppInterface?>(), chosen)

        openInterfaces()
        press(Remote.DOWN, Remote.DOWN, Remote.OK)
        compose.waitUntil(HANG_GUARD_MS) { chosen.toList() == listOf(AppInterface.TOUCH) }
    }

    @Test
    fun aChildGivesThePinBeforeAnythingChanges() {
        start()
        val child = child()
        runBlocking { assertTrue(graph.useProfile(child).await()) }
        awaitCursor("Delta")
        openSettings()
        toTheInterface()
        openInterfaces()
        press(Remote.DOWN, Remote.DOWN, Remote.OK)
        awaitPin()
        press(Remote.DOWN, Remote.RIGHT, Remote.OK)
        awaitNoDialog()
        // Nor by any other way to ask for it.
        listOf(null, AppInterface.TV, AppInterface.TOUCH).forEach { assertEquals(SettingEnd.LOCKED, runBlocking { graph.chooseInterface(it).await() }) }
        assertEquals("nothing is written without it", emptyList<AppInterface?>(), chosen)

        openInterfaces()
        press(Remote.DOWN, Remote.DOWN, Remote.OK)
        awaitPin()
        pin(CODE)
        compose.waitUntil(HANG_GUARD_MS) { chosen.toList() == listOf(AppInterface.TOUCH) }
    }
}
