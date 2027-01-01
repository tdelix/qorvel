package io.github.zimbrel.qorvel.core.settings

import io.github.zimbrel.qorvel.core.overlay.ListGesture
import io.github.zimbrel.qorvel.core.overlay.OverlayState
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.RecordChange
import io.github.zimbrel.qorvel.core.overlay.SourceGestures

/**
 * The settings of profile [profileId] that its devices share, for whoever has the records rather than the database of the app. A device that keeps a value of its own goes on
 * with that one. With [sourceId], those of the list of that source: the ranking and the way of the groups are chosen for it alone.
 */
class ProfileSettings(private val state: OverlayState, private val profileId: String, private val sourceId: String? = null) {
    /** Those there are to choose, by their key; what was never chosen is cleared. What the profile is, and what locks it, are none of them. */
    val chosen: Map<String, OverlayValue> get() = OFFERED.mapValues { (_, setting) -> former(SettingTarget(setting, profileId)) }

    /** What sets [values], by their key, in one gesture: cleared for what the app does until it is told. Null once the profile is gone. */
    fun set(values: Map<String, OverlayValue>): ListGesture? {
        val targets = values.entries.associate { (key, value) ->
            val setting = requireNotNull(OFFERED[key]) { "$key: no setting that a profile chooses" }
            require(value.isOf(setting.type)) { "$key: a value of another type" }
            SettingTarget(setting, profileId) to value
        }
        if (profileId !in state.profiles()) return null
        // Written again, what is there already would win over what another device chooses meanwhile.
        val changed = targets.filter { (target, value) -> former(target) != value }
        val (ofSource, common) = changed.entries.partition { (target, _) -> sourceId != null && target.isOfASource() }
        val own = ofSource.map { (target, value) -> SourceGestures(profileId, state.partsOf(profileId, checkNotNull(sourceId)), isChild = false).choose(target.field, value, state.fieldsOf(target.record.encode())) }
        return ListGesture(common.map { (target, value) -> target.changeTo(value) } + own.flatMap { it.changes }, common.map { (target, _) -> target.changeTo(former(target)) } + own.flatMap { it.undo })
    }

    private fun SettingTarget.changeTo(value: OverlayValue) = RecordChange.Field(record.encode(), field, value)

    private fun OverlayValue.isOf(type: SettingType): Boolean = when (this) {
        OverlayValue.Cleared -> true
        is OverlayValue.Text -> type == SettingType.TEXT
        is OverlayValue.Integer -> type == SettingType.INTEGER || (type == SettingType.FLAG && value in 0..1)
        is OverlayValue.Sealed -> false
    }

    private fun SettingTarget.isOfASource() = setting.place == SettingPlace.LAYOUT && field in SourceGestures.OF_A_SOURCE

    private fun former(target: SettingTarget): OverlayValue = target.record.encode().let { record ->
        if (sourceId == null || !target.isOfASource()) state.valueOf(record, target.field)
        else state.partsOf(profileId, sourceId).fieldsOf(state.fieldsOf(record))[target.field]?.value ?: OverlayValue.Cleared
    }

    private companion object {
        val OFFERED = SettingRegistry.ALL.settings.filter { it.heading != null && SettingScope.PROFILE in it.allowed }.associateBy { it.key }
    }
}
