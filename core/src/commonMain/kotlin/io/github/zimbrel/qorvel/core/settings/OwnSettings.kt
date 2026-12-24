package io.github.zimbrel.qorvel.core.settings

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlin.time.Clock

/** Which settings of a profile this device keeps for itself, for the user to choose: none yet. */
class OwnSettings(private val database: QorvelDatabase, private val clock: Clock) {
    fun follow(profileId: String): Flow<Map<String, Boolean>?> = flowOf(null)

    fun setOwn(profileId: String, keys: Collection<String>, isOwn: Boolean) = Unit
}

/** The setting [key] of [profileId]. */
internal fun settingTarget(key: String, profileId: String) = SettingTarget(checkNotNull(SettingRegistry.ALL.find(key)) { "$key is no setting" }, profileId)

internal fun QorvelDatabase.isOwn(target: SettingTarget): Boolean = OwnSettingStore(DeviceSettingStore(this, Clock.System)).isOwn(target)

/** Whether [value] is one of those that this version has for this setting: any, for now. */
fun Setting.takes(value: OverlayValue): Boolean = true
