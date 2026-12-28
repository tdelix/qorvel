package io.github.zimbrel.qorvel.tv.entry

import android.content.Context
import io.github.zimbrel.qorvel.core.db.DriverFactory
import io.github.zimbrel.qorvel.core.device.AppInterface
import io.github.zimbrel.qorvel.core.device.InterfaceState
import io.github.zimbrel.qorvel.core.device.InterfaceStore

/** The interface of this device, in a small file of its own: it is read at each start, before the database is opened. */
class InterfacePrefs(private val context: Context) : InterfaceStore {
    private val file by lazy { context.getSharedPreferences("interface", Context.MODE_PRIVATE) }

    override fun load(): InterfaceState = InterfaceState.of(file.all.mapNotNull { (key, value) -> (value as? String)?.let { key to it } }.toMap())

    override fun save(state: InterfaceState): Boolean = file.edit().clear().apply { state.values().forEach(::putString) }.commit()

    /**
     * The state this start opens on, the device being recognised the first time and never again: an update of Android changes nothing by itself.
     * The app that was already there, its database shows it, was the one of the TV and stays so. Nothing is opened as long as the user alone
     * can tell: [InterfaceState.opened] is null then.
     */
    fun startRecognised(recognise: () -> AppInterface? = { interfaceOf(signsOf(context)) }): InterfaceState {
        val state = start()
        if (state.opened != null) return state
        val isInstalled = context.getDatabasePath(DriverFactory.DATABASE_NAME).exists()
        val found = (if (isInstalled) AppInterface.TV else recognise()) ?: return state
        return state.copy(detected = found).also(::save)
    }
}
