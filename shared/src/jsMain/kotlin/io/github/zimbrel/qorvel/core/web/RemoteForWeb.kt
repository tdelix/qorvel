@file:OptIn(ExperimentalJsExport::class)
@file:JsExport

package io.github.zimbrel.qorvel.core.web

import io.github.zimbrel.qorvel.core.remote.CONTEXTS_WITH_A_SCREEN
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.KeyPress
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.core.remote.choicesFor
import io.github.zimbrel.qorvel.core.remote.shown

// The table of the remote as the settings of the TV show it. Screens, gestures and actions are the names of the file of a mapping, keys the
// codes Android gives them.

/** What the user set: [action] for [key] pressed with [gesture] on the screen [context], every screen when null. */
class RemoteSetting(val context: String?, val key: Int, val gesture: String, val action: String)

/**
 * One cell of the table.
 *
 * @property action what the press does as it is felt; null when nothing, or when a kept key does not do the same on every screen.
 * @property isProtected the key keeps what it does: nothing is offered.
 * @property choices what may be set there; null takes the setting away.
 */
class RemoteCell(val action: String?, val isProtected: Boolean, val choices: Array<String?>)

/** Making one throws on a name this version does not know, and on a key that keeps the standard navigation. */
class Remote(settings: Array<RemoteSetting>) {
    private val mapping = settings.partition { it.context != null }.let { (own, everywhere) ->
        RemoteMapping(
            own.associate { KeyBinding(contextOf(it.context!!), it.key, gestureOf(it.gesture)) to actionOf(it.action) },
            everywhere.associate { KeyPress(it.key, gestureOf(it.gesture)) to actionOf(it.action) },
        )
    }

    /** What [key] does with [gesture] on the screen [context], or for every screen when null. */
    fun cell(context: String?, key: Int, gesture: String): RemoteCell {
        val screen = context?.let(::contextOf)
        val press = KeyPress(key, gestureOf(gesture))
        val choices = choicesFor(screen, press)
        return RemoteCell(mapping.shown(screen, press)?.name, choices.isEmpty(), choices.map { it?.name }.toTypedArray())
    }
}

/** A screen with its own keys; a key free on it does what it does on [parent]. [isThere] is false for a screen still to come. */
class RemoteScreen(val id: String, val parent: String?, val isThere: Boolean)

/** Every screen, in the order of the app. */
fun remoteScreens(): Array<RemoteScreen> = RemoteContext.entries.map { RemoteScreen(it.id, it.parent?.id, it in CONTEXTS_WITH_A_SCREEN) }.toTypedArray()

private fun contextOf(id: String) = requireNotNull(RemoteContext.entries.find { it.id == id }) { "Unknown screen" }

private fun gestureOf(name: String) = requireNotNull(io.github.zimbrel.qorvel.core.remote.Gesture.entries.find { it.name == name }) { "Unknown gesture" }

private fun actionOf(name: String) = requireNotNull(RemoteAction.entries.find { it.name == name }) { "Unknown action" }
