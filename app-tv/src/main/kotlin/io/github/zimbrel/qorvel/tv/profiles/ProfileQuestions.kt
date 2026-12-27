package io.github.zimbrel.qorvel.tv.profiles

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.menu_rename
import io.github.zimbrel.qorvel.resources.profiles_add
import io.github.zimbrel.qorvel.resources.profiles_add_child
import io.github.zimbrel.qorvel.resources.profiles_advice
import io.github.zimbrel.qorvel.resources.profiles_advice_there
import io.github.zimbrel.qorvel.resources.profiles_advice_why
import io.github.zimbrel.qorvel.resources.profiles_cap
import io.github.zimbrel.qorvel.resources.profiles_cap_help
import io.github.zimbrel.qorvel.resources.profiles_cap_none
import io.github.zimbrel.qorvel.resources.profiles_cap_now
import io.github.zimbrel.qorvel.resources.profiles_cap_years
import io.github.zimbrel.qorvel.resources.profiles_delete
import io.github.zimbrel.qorvel.resources.profiles_delete_ask
import io.github.zimbrel.qorvel.resources.profiles_delete_what
import io.github.zimbrel.qorvel.resources.profiles_name
import io.github.zimbrel.qorvel.resources.profiles_pin_change
import io.github.zimbrel.qorvel.resources.profiles_pin_make
import io.github.zimbrel.qorvel.resources.profiles_pin_needed
import io.github.zimbrel.qorvel.resources.profiles_pin_remove
import io.github.zimbrel.qorvel.resources.update_later
import io.github.zimbrel.qorvel.tv.organize.Answer
import io.github.zimbrel.qorvel.tv.organize.Question
import io.github.zimbrel.qorvel.tv.organize.QuestionDialog
import io.github.zimbrel.qorvel.tv.settings.Choice
import io.github.zimbrel.qorvel.tv.settings.ChoiceDialog
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun NameDialog(wanted: Wanted, onSave: (String) -> Unit, onCancel: () -> Unit) = QuestionDialog(
    Question(
        when (wanted) {
            is Wanted.Rename -> Res.string.menu_rename
            Wanted.Add(isChild = true) -> Res.string.profiles_add_child
            else -> Res.string.profiles_add
        },
        subject = null,
        Res.string.profiles_name,
        // The translated name of the first profile: left as it is, it stays translated.
        proposed = (wanted as? Wanted.Rename)?.let { profileDisplayName(it.profile.name) }.orEmpty(),
        Answer.NAME,
    ),
    onSave = { name -> name?.let(onSave) },
    onCancel,
)

/** What can be done with [profile]: what is null cannot be. Its PIN stays for as long as something needs it. */
@Composable
internal fun EditDialog(
    profile: ViewerProfile,
    onRename: () -> Unit,
    onPin: (() -> Unit)?,
    onClearPin: (() -> Unit)?,
    onCap: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onCancel: () -> Unit,
) = CadranDialog(onCancel, Modifier.asking(profileDisplayName(profile.name))) {
    val focus = remember { FocusRequester() }
    Text(profileDisplayName(profile.name), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Button(onRename, Modifier.focusRequester(focus), colors = cadranButtonColors()) { Text(stringResource(Res.string.menu_rename)) }
    onPin?.let { Button(it, colors = cadranButtonColors()) { Text(stringResource(if (profile.hasPin) Res.string.profiles_pin_change else Res.string.profiles_pin_make)) } }
    onCap?.let {
        Button(it, colors = cadranButtonColors()) { Text(stringResource(Res.string.profiles_cap_now, profile.ratingCap?.let { age -> years(age) } ?: stringResource(Res.string.profiles_cap_none))) }
    }
    onClearPin?.let {
        if (profile.ratingCap == null) Button(it, colors = cadranButtonColors()) { Text(stringResource(Res.string.profiles_pin_remove)) }
        else Text(stringResource(Res.string.profiles_pin_needed), style = MaterialTheme.typography.bodySmall)
    }
    onDelete?.let { Button(it, colors = cadranButtonColors()) { Text(stringResource(Res.string.profiles_delete)) } }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
internal fun years(age: Int): String = stringResource(Res.string.profiles_cap_years, age)

/** The highest age of the programmes that [profile] watches without its PIN. */
@Composable
internal fun CapDialog(profile: ViewerProfile, onChoose: (Int?) -> Unit, onCancel: () -> Unit) = ChoiceDialog(
    stringResource(Res.string.profiles_cap),
    // One set otherwise is kept among them.
    listOf(Choice<Int?>(null, stringResource(Res.string.profiles_cap_none))) + (CAPS + listOfNotNull(profile.ratingCap)).distinct().sorted().map { Choice(it, years(it)) },
    profile.ratingCap, onChoose, onCancel,
    help = stringResource(Res.string.profiles_cap_help),
)

/** Those the ratings of the guides come to most often; above the last one, there is nothing left to lock. */
private val CAPS = listOf(6, 10, 12, 14, 16)

/** What [profile], an adult's without a PIN, leaves open; without [onMake], it is to be given one from itself. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdviceDialog(profile: ViewerProfile, onMake: (() -> Unit)?, onCancel: () -> Unit) = CadranDialog(
    onCancel, Modifier.asking(stringResource(Res.string.profiles_advice, profileDisplayName(profile.name)), stringResource(Res.string.profiles_advice_why)),
) {
    val focus = remember { FocusRequester() }
    Text(stringResource(Res.string.profiles_advice, profileDisplayName(profile.name)), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(Res.string.profiles_advice_why))
    if (onMake == null) Text(stringResource(Res.string.profiles_advice_there))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        onMake?.let { Button(it, Modifier.focusRequester(focus), colors = cadranButtonColors()) { Text(stringResource(Res.string.profiles_pin_make)) } }
        Button(onCancel, if (onMake == null) Modifier.focusRequester(focus) else Modifier, colors = cadranButtonColors()) {
            Text(stringResource(if (onMake == null) Res.string.guide_close else Res.string.update_later))
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** The last question before [profile] goes for good, over the answer that keeps it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DeleteDialog(profile: ViewerProfile, onDelete: () -> Unit, onCancel: () -> Unit) = CadranDialog(
    onCancel, Modifier.asking(stringResource(Res.string.profiles_delete_ask, profileDisplayName(profile.name)), stringResource(Res.string.profiles_delete_what)),
) {
    val focus = remember { FocusRequester() }
    Text(stringResource(Res.string.profiles_delete_ask, profileDisplayName(profile.name)), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(Res.string.profiles_delete_what))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onCancel, Modifier.focusRequester(focus), colors = cadranButtonColors()) { Text(stringResource(Res.string.ask_cancel)) }
        Button(onDelete, colors = cadranButtonColors()) { Text(stringResource(Res.string.profiles_delete)) }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
