package io.github.zimbrel.qorvel.tv.profiles

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.pin_create
import io.github.zimbrel.qorvel.resources.pin_new
import io.github.zimbrel.qorvel.resources.pin_new_of
import io.github.zimbrel.qorvel.resources.profiles_add
import io.github.zimbrel.qorvel.resources.profiles_add_child
import io.github.zimbrel.qorvel.resources.profiles_adults_hide
import io.github.zimbrel.qorvel.resources.profiles_adults_show
import io.github.zimbrel.qorvel.resources.profiles_cap_now
import io.github.zimbrel.qorvel.resources.profiles_child
import io.github.zimbrel.qorvel.resources.profiles_current
import io.github.zimbrel.qorvel.resources.profiles_edit
import io.github.zimbrel.qorvel.resources.profiles_failed
import io.github.zimbrel.qorvel.resources.profiles_pin_removed
import io.github.zimbrel.qorvel.resources.profiles_pin_saved
import io.github.zimbrel.qorvel.resources.profiles_title
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranListItemBorder
import io.github.zimbrel.qorvel.tv.ui.theme.cadranListItemColors
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * What the profiles take from the app. Each change goes on whatever becomes of the screen, and ends with whether it was made: from a
 * child's profile, none is without its pass.
 */
class ProfilesSource(
    val all: Flow<List<ViewerProfile>>,
    /** A child's profile when it is given a PIN. */
    val create: (name: String, childPin: Pin?, pass: PinPass?) -> Deferred<Boolean>,
    val rename: (id: String, name: String, pass: PinPass?) -> Deferred<Boolean>,
    /** Not for the one in use, whose screens are to be left first. */
    val delete: (id: String, passes: List<PinPass>) -> Deferred<Boolean>,
    /** Asks for the PIN of a profile. */
    val pin: (profileId: String) -> PinSource,
    /** Gives the profile in use its first one. */
    val createPin: (Pin) -> Deferred<PinPass?>,
    /** Gives a profile a PIN, whatever it had, with the pass of the one in use when it has one. */
    val setPin: (id: String, pin: Pin, pass: PinPass?) -> Deferred<Boolean>,
    /** Takes the PIN of a profile away, with its pass. */
    val clearPin: (id: String, pass: PinPass?) -> Deferred<Boolean>,
    /** Sets the highest age of the programmes of a profile that has a PIN, or none. */
    val cap: (id: String, years: Int?, pass: PinPass?) -> Deferred<Boolean>,
)

/**
 * The profiles over the screen, with the remote alone: OK on one uses it, the button beside it leads to what can be done
 * with it, the last ones add another.
 * When [current], the one in use, is a child's, all of that asks for its PIN first. One that has a PIN is deleted with it, from any of them,
 * but is given another one from an adult's, with the PIN of that one: the former may be forgotten.
 *
 * The adult channels are shown from here too, by the PIN of the profile, made first when it has none; a child's is not offered it.
 *
 * @param onUse another profile was chosen.
 * @param onDelete the one in use is to be deleted, the others being so from here.
 * @param onAdults the adult channels are to show, or to hide again without a pass.
 */
@Composable
internal fun ProfilesDialog(
    current: ViewerProfile,
    source: ProfilesSource,
    showsAdults: Boolean,
    onUse: (id: String, pass: PinPass?) -> Unit,
    onDelete: (passes: List<PinPass>) -> Unit,
    onAdults: (PinPass?) -> Unit,
    onClose: () -> Unit,
) {
    val profiles by remember(source) { source.all }.collectAsState(emptyList())
    var step by remember { mutableStateOf<Step?>(null) }
    var told by remember { mutableStateOf<Told?>(null) }
    val scope = rememberCoroutineScope()
    // The first PIN being made.
    var creating by remember { mutableStateOf<Job?>(null) }
    // How many were deleted from here: the button that had the focus goes with each.
    var deleted by remember { mutableIntStateOf(0) }
    // Whoever comes back to the app may be the child: no PIN is left in its field, and none that is still looked at, or was given, opens anything.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (current.isChild || (step !is Step.Editing && step !is Step.Naming)) step = null
        creating?.cancel()
    }
    // As they are now: one may have been given its PIN in here.
    fun now(profile: ViewerProfile) = profiles.firstOrNull { it.id == profile.id } ?: profile
    // Asked for here: a screen left at once would never start it.
    fun save(change: Deferred<Boolean>, done: Told? = null, then: () -> Unit = {}) {
        step = null
        told = null
        scope.launch {
            val isDone = change.await()
            told = if (isDone) done else Told(Res.string.profiles_failed, isFailure = true)
            if (isDone) then()
        }
    }
    val go = { wanted: Wanted, passes: List<PinPass> ->
        val pass = passes.firstOrNull { it.profileId == current.id }
        when (wanted) {
            is Wanted.Use -> onUse(wanted.id, pass)
            is Wanted.Adults -> onAdults(pass)
            is Wanted.Rename, is Wanted.Add -> step = Step.Naming(wanted, pass)
            is Wanted.Delete -> step = Step.Deleting(wanted.profile, passes)
            is Wanted.GivePin -> step = Step.GivingPin(wanted, pass)
            is Wanted.ClearPin ->
                save(source.clearPin(wanted.profile.id, passes.firstOrNull { it.profileId == wanted.profile.id }), Told(Res.string.profiles_pin_removed))
            is Wanted.Cap -> step = Step.Capping(wanted.profile, pass)
        }
    }
    // The PIN of the one in use when it is a child's, or when it answers for that; then that of the one to change when it is asked for.
    fun ask(wanted: Wanted, passes: List<PinPass> = emptyList()) {
        val its = now(current)
        val isAsked = its.isChild || when (wanted) {
            is Wanted.GivePin -> its.hasPin
            is Wanted.Cap -> wanted.profile.id == its.id && its.ratingCap != null
            else -> false
        }
        val other = when (wanted) {
            is Wanted.Delete -> now(wanted.profile)
            is Wanted.ClearPin -> now(wanted.profile)
            else -> null
        }
        val next = listOfNotNull(its.takeIf { isAsked }, other?.takeIf { it.hasPin }).firstOrNull { profile -> passes.none { it.profileId == profile.id } }
        if (next == null) go(wanted, passes) else step = Step.Unlocking(wanted, next, passes)
    }
    // The adults' profiles without a PIN let anyone past that of the child's. That of the one in use last: it would be asked for with each of the others.
    fun advise(without: List<ViewerProfile>) {
        if (step == null) without.firstOrNull()?.let { step = Step.Advising(it, without.drop(1)) }
    }
    CadranDialog(onClose, Modifier.asking(stringResource(Res.string.profiles_title))) {
        Text(stringResource(Res.string.profiles_title), style = MaterialTheme.typography.titleLarge)
        profiles.forEach { profile ->
            key(profile.id) {
                ProfileRow(
                    profile, profile.id == current.id, deleted,
                    onUse = { if (profile.id == current.id) onClose() else ask(Wanted.Use(profile.id)) },
                    onEdit = { step = Step.Editing(profile) },
                )
            }
        }
        Button({ ask(Wanted.Add(isChild = false)) }, colors = cadranButtonColors()) { Text(stringResource(Res.string.profiles_add)) }
        Button({ ask(Wanted.Add(isChild = true)) }, colors = cadranButtonColors()) { Text(stringResource(Res.string.profiles_add_child)) }
        if (!current.isChild) {
            Button(
                { if (showsAdults) onAdults(null) else step = if (now(current).hasPin) Step.Unlocking(Wanted.Adults, current, emptyList()) else Step.CreatingPin },
                colors = cadranButtonColors(),
            ) { Text(stringResource(if (showsAdults) Res.string.profiles_adults_hide else Res.string.profiles_adults_show)) }
        }
        told?.let { its ->
            // Where there are many profiles, the remote may be far above it.
            val place = remember { BringIntoViewRequester() }
            Text(
                stringResource(its.text), Modifier.bringIntoViewRequester(place).semantics { liveRegion = LiveRegionMode.Polite },
                color = if (its.isFailure) MaterialTheme.colorScheme.error else Color.Unspecified,
            )
            LaunchedEffect(its) { place.bringIntoView() }
        }
    }
    when (val at = step) {
        null -> Unit
        // One PIN may follow another: each has its field.
        is Step.Unlocking -> key(at) {
            PinDialog(
                remember { source.pin(at.profile.id) },
                onRight = { if (step === at) if (at.wanted == Wanted.Adults) go(at.wanted, listOf(it)) else ask(at.wanted, at.passes + it) },
                onCancel = { step = null },
                whose = at.profile.takeIf { it.id != current.id }?.let { profileDisplayName(it.name) },
            )
        }
        is Step.Editing -> EditDialog(
            at.profile,
            onRename = { ask(Wanted.Rename(at.profile)) },
            onPin = { ask(Wanted.GivePin(at.profile)) }.takeIf { !current.isChild || at.profile.id == current.id },
            onClearPin = { ask(Wanted.ClearPin(at.profile)) }.takeIf { !current.isChild && !at.profile.isChild && at.profile.hasPin },
            // One without a PIN would be given one first, which no child's profile does.
            onCap = { ask(Wanted.Cap(at.profile)) }.takeIf { !current.isChild || at.profile.hasPin },
            // Never the last one of an adult.
            onDelete = { ask(Wanted.Delete(at.profile)) }.takeIf { profiles.any { it.id != at.profile.id && !it.isChild } },
            onCancel = { step = null },
        )
        is Step.Deleting -> DeleteDialog(
            at.profile,
            onDelete = {
                if (at.profile.id == current.id) onDelete(at.passes) else save(source.delete(at.profile.id, at.passes)) { deleted++ }
            },
            onCancel = { step = null },
        )
        is Step.Naming -> NameDialog(
            at.wanted,
            onSave = { name ->
                when (val wanted = at.wanted) {
                    is Wanted.Rename -> save(source.rename(wanted.profile.id, name, at.pass))
                    is Wanted.Add -> if (wanted.isChild) step = Step.NamedChild(name, at.pass) else save(source.create(name, null, at.pass))
                    else -> Unit
                }
            },
            onCancel = { step = null },
        )
        is Step.NamedChild -> NewPinDialog(
            stringResource(Res.string.pin_new),
            onSave = { pin ->
                save(source.create(at.name, pin, at.pass)) { advise(profiles.filter { !it.isChild && !it.hasPin }.sortedBy { it.id == current.id }) }
            },
            onCancel = { step = null },
        )
        is Step.Advising -> AdviceDialog(
            at.profile,
            onMake = { ask(Wanted.GivePin(at.profile, advised = at.others)) }.takeIf { !current.isChild },
            onCancel = { step = null },
        )
        is Step.GivingPin -> NewPinDialog(
            stringResource(Res.string.pin_new_of, profileDisplayName(at.wanted.profile.name)),
            onSave = { pin ->
                val (profile, cap, advised) = at.wanted
                val pass = at.pass
                save(source.setPin(profile.id, pin, pass), Told(Res.string.profiles_pin_saved)) {
                    if (cap != null) save(source.cap(profile.id, cap, pass)) else advise(advised)
                }
            },
            onCancel = { step = null },
        )
        is Step.Capping -> CapDialog(
            at.profile,
            onChoose = { years ->
                when {
                    years == at.profile.ratingCap -> step = null
                    years == null || now(at.profile).hasPin -> save(source.cap(at.profile.id, years, at.pass))
                    // Nothing would let it past its limit.
                    else -> ask(Wanted.GivePin(at.profile, years), listOfNotNull(at.pass))
                }
            },
            onCancel = { step = null },
        )
        Step.CreatingPin -> NewPinDialog(
            stringResource(Res.string.pin_create),
            onSave = { pin ->
                step = null
                told = null
                val created = source.createPin(pin)
                creating = scope.launch { created.await()?.let { onAdults(it) } ?: run { told = Told(Res.string.profiles_failed, isFailure = true) } }
            },
            onCancel = { step = null },
        )
    }
}

/** What became of the last change, under the profiles. */
private class Told(val text: StringResource, val isFailure: Boolean = false)

/** What was asked of the profiles. */
internal sealed interface Wanted {
    data class Use(val id: String) : Wanted
    data class Rename(val profile: ViewerProfile) : Wanted
    data class Delete(val profile: ViewerProfile) : Wanted
    data class Add(val isChild: Boolean) : Wanted
    data object Adults : Wanted

    /** A PIN in place of any other; then [cap], which waits for it, or the same advice for the profiles of [advised]. */
    data class GivePin(val profile: ViewerProfile, val cap: Int? = null, val advised: List<ViewerProfile> = emptyList()) : Wanted
    data class ClearPin(val profile: ViewerProfile) : Wanted
    data class Cap(val profile: ViewerProfile) : Wanted
}

/** What is still to be given for it. */
private sealed interface Step {
    /** [profile] is the one whose PIN is asked for, after those that gave [passes]. */
    class Unlocking(val wanted: Wanted, val profile: ViewerProfile, val passes: List<PinPass>) : Step
    class Editing(val profile: ViewerProfile) : Step
    class Deleting(val profile: ViewerProfile, val passes: List<PinPass>) : Step
    class Naming(val wanted: Wanted, val pass: PinPass?) : Step
    data object CreatingPin : Step

    /** The child's profile to add still needs its PIN. */
    class NamedChild(val name: String, val pass: PinPass?) : Step

    /** [profile] is to have a PIN too, then [others]. */
    class Advising(val profile: ViewerProfile, val others: List<ViewerProfile>) : Step
    class GivingPin(val wanted: Wanted.GivePin, val pass: PinPass?) : Step
    class Capping(val profile: ViewerProfile, val pass: PinPass?) : Step
}

/** The focus comes to the one in use at first, and again each time [deleted] changes. */
@Composable
private fun ProfileRow(profile: ViewerProfile, isCurrent: Boolean, deleted: Int, onUse: () -> Unit, onEdit: () -> Unit) {
    val focus = remember { FocusRequester() }
    val about = listOfNotNull(
        stringResource(Res.string.profiles_child).takeIf { profile.isChild },
        profile.ratingCap?.let { stringResource(Res.string.profiles_cap_now, years(it)) },
    ).joinToString(" · ")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        ListItem(
            selected = isCurrent,
            onClick = onUse,
            headlineContent = { Text(profileDisplayName(profile.name), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            supportingContent = about.takeIf { it.isNotEmpty() }?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            trailingContent = if (isCurrent) ({ Text(stringResource(Res.string.profiles_current), maxLines = 1) }) else null,
            modifier = Modifier.weight(1f).then(if (isCurrent) Modifier.focusRequester(focus) else Modifier),
            colors = cadranListItemColors(),
            border = cadranListItemBorder(),
        )
        // Read aloud, it says which one.
        val spoken = "${stringResource(Res.string.profiles_edit)}, ${profileDisplayName(profile.name)}"
        Button(onEdit, Modifier.semantics { contentDescription = spoken }, colors = cadranButtonColors()) { Text(stringResource(Res.string.profiles_edit), maxLines = 1) }
    }
    // The profiles are read once the dialog is there.
    if (isCurrent) LaunchedEffect(deleted) { focus.requestFocus() }
}
