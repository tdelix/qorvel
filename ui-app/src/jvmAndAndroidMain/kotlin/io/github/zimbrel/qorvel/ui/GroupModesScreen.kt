package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.app_back
import io.github.zimbrel.qorvel.resources.groups_about_country
import io.github.zimbrel.qorvel.resources.groups_about_global
import io.github.zimbrel.qorvel.resources.groups_about_provider
import io.github.zimbrel.qorvel.resources.groups_mode_country
import io.github.zimbrel.qorvel.resources.groups_mode_global
import io.github.zimbrel.qorvel.resources.groups_mode_provider
import io.github.zimbrel.qorvel.resources.groups_title
import io.github.zimbrel.qorvel.resources.profiles_failed
import io.github.zimbrel.qorvel.resources.settings_group_variants
import io.github.zimbrel.qorvel.resources.settings_group_variants_about
import io.github.zimbrel.qorvel.resources.settings_off
import io.github.zimbrel.qorvel.resources.settings_on
import io.github.zimbrel.qorvel.resources.settings_shown_names
import io.github.zimbrel.qorvel.resources.settings_shown_names_about
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** How the profile in use looks at the groups, and how it asks to change it: each change goes on whatever becomes of the screen. */
class GroupModesSource(
    val mode: suspend () -> GroupMode,
    val chooseMode: (GroupMode) -> Deferred<SettingEnd>,
    val groupsVariants: suspend () -> Boolean,
    val groupVariants: (Boolean) -> Deferred<SettingEnd>,
    val simplifiesNames: suspend () -> Boolean,
    val simplifyNames: (Boolean) -> Deferred<SettingEnd>,
) {
    constructor(data: AppData) : this(
        data::groupMode, data::chooseGroupMode, data::groupsVariants, data::groupVariants, data::simplifiesNames, data::simplifyNames,
    )
}

/** The mode of the groups, and whether the qualities of a channel make one line and its name is simplified. */
@Composable
fun GroupModesScreen(source: GroupModesSource, onClose: () -> Unit, modifier: Modifier = Modifier) {
    var mode by remember(source) { mutableStateOf<GroupMode?>(null) }
    var variants by remember(source) { mutableStateOf<Boolean?>(null) }
    var simple by remember(source) { mutableStateOf<Boolean?>(null) }
    var notMade by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(source) {
        mode = source.mode()
        variants = source.groupsVariants()
        simple = source.simplifiesNames()
    }

    /** Shows what was asked once it is kept; what was not kept is said, and the screen keeps what it had. */
    fun <T> change(write: () -> Deferred<SettingEnd>, shown: T, show: (T) -> Unit) {
        scope.launch {
            val end = write().await()
            notMade = end != SettingEnd.DONE
            if (end == SettingEnd.DONE) show(shown)
        }
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClose), contentAlignment = Alignment.CenterStart) {
            BasicText("‹ " + stringResource(Res.string.app_back), style = style(15, LocalUiAppColors.current.accent, FontWeight.Bold))
        }
        BasicText(stringResource(Res.string.groups_title), style = style(22, CadranColors.Text, FontWeight.ExtraBold), modifier = Modifier.semantics { heading() })
        if (notMade) BasicText(stringResource(Res.string.profiles_failed), style = style(15, ERROR), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
        GroupMode.entries.forEach { entry ->
            val chosen = entry == mode
            Column(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).background(CadranColors.Surface, ROUND)
                    .border(1.dp, if (chosen) LocalUiAppColors.current.accent else CadranColors.Hairline, ROUND)
                    .selectable(chosen, enabled = mode != null, role = Role.RadioButton) { change({ source.chooseMode(entry) }, entry) { mode = it } }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                BasicText(stringResource(entry.title), style = style(16, CadranColors.Text, if (chosen) FontWeight.Bold else FontWeight.Normal))
                BasicText(stringResource(entry.about), style = style(13, CadranColors.TextSecondary))
            }
        }
        Switch(Res.string.settings_group_variants, Res.string.settings_group_variants_about, variants) { change({ source.groupVariants(it) }, it) { on -> variants = on } }
        Switch(Res.string.settings_shown_names, Res.string.settings_shown_names_about, simple) { change({ source.simplifyNames(it) }, it) { on -> simple = on } }
    }
}

@Composable
private fun Switch(title: StringResource, about: StringResource, value: Boolean?, onChange: (Boolean) -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value == true, enabled = value != null, role = Role.Switch, onValueChange = onChange).padding(vertical = 8.dp),
    ) {
        BasicText(stringResource(title), style = style(16, CadranColors.Text, FontWeight.Bold))
        BasicText(stringResource(about), style = style(13, CadranColors.TextSecondary))
        value?.let { BasicText(stringResource(if (it) Res.string.settings_on else Res.string.settings_off), style = style(14, LocalUiAppColors.current.accent, FontWeight.Bold)) }
    }
}

private val GroupMode.title: StringResource
    get() = when (this) {
        GroupMode.PROVIDER -> Res.string.groups_mode_provider
        GroupMode.COUNTRY -> Res.string.groups_mode_country
        GroupMode.GLOBAL -> Res.string.groups_mode_global
    }

private val GroupMode.about: StringResource
    get() = when (this) {
        GroupMode.PROVIDER -> Res.string.groups_about_provider
        GroupMode.COUNTRY -> Res.string.groups_about_country
        GroupMode.GLOBAL -> Res.string.groups_about_global
    }

@Composable
private fun style(size: Int, color: Color, weight: FontWeight = FontWeight.Normal) =
    TextStyle(color = color, fontSize = size.sp, fontWeight = weight, fontFamily = LocalUiAppFont.current)

private val ROUND = RoundedCornerShape(10.dp)
private val ERROR = Color(0xFFF0686C)
