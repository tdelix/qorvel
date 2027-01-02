package io.github.zimbrel.qorvel.ui.profiles

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.menu_rename
import io.github.zimbrel.qorvel.resources.pin_create
import io.github.zimbrel.qorvel.resources.pin_new
import io.github.zimbrel.qorvel.resources.pin_new_of
import io.github.zimbrel.qorvel.resources.profiles_add
import io.github.zimbrel.qorvel.resources.profiles_add_child
import io.github.zimbrel.qorvel.resources.profiles_adults_hide
import io.github.zimbrel.qorvel.resources.profiles_adults_show
import io.github.zimbrel.qorvel.resources.profiles_advice
import io.github.zimbrel.qorvel.resources.profiles_advice_there
import io.github.zimbrel.qorvel.resources.profiles_advice_why
import io.github.zimbrel.qorvel.resources.profiles_cap
import io.github.zimbrel.qorvel.resources.profiles_cap_help
import io.github.zimbrel.qorvel.resources.profiles_cap_none
import io.github.zimbrel.qorvel.resources.profiles_cap_now
import io.github.zimbrel.qorvel.resources.profiles_cap_years
import io.github.zimbrel.qorvel.resources.profiles_child
import io.github.zimbrel.qorvel.resources.profiles_current
import io.github.zimbrel.qorvel.resources.profiles_delete
import io.github.zimbrel.qorvel.resources.profiles_delete_ask
import io.github.zimbrel.qorvel.resources.profiles_delete_what
import io.github.zimbrel.qorvel.resources.profiles_edit
import io.github.zimbrel.qorvel.resources.profiles_failed
import io.github.zimbrel.qorvel.resources.profiles_name
import io.github.zimbrel.qorvel.resources.profiles_not_changed
import io.github.zimbrel.qorvel.resources.profiles_not_deleted
import io.github.zimbrel.qorvel.resources.profiles_pin_change
import io.github.zimbrel.qorvel.resources.profiles_pin_make
import io.github.zimbrel.qorvel.resources.profiles_pin_needed
import io.github.zimbrel.qorvel.resources.profiles_pin_remove
import io.github.zimbrel.qorvel.resources.profiles_pin_removed
import io.github.zimbrel.qorvel.resources.profiles_pin_saved
import io.github.zimbrel.qorvel.resources.profiles_title
import io.github.zimbrel.qorvel.resources.update_later
import io.github.zimbrel.qorvel.tv.profiles.ProfileCreation
import io.github.zimbrel.qorvel.tv.profiles.ProfilesSource
import io.github.zimbrel.qorvel.tv.profiles.Wanted
import io.github.zimbrel.qorvel.tv.profiles.pinToAsk
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.BackLabel
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.OnDeparture
import io.github.zimbrel.qorvel.ui.Viewer
import io.github.zimbrel.qorvel.ui.Viewers
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.NameQuestion
import io.github.zimbrel.qorvel.ui.live.NameSheet
import io.github.zimbrel.qorvel.ui.live.Sheet
import io.github.zimbrel.qorvel.ui.live.SheetPanel
import io.github.zimbrel.qorvel.ui.live.text
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the screen of the profiles asks of the app for the one in use. */
internal class ProfileChanges(
    val use: (id: String, pass: PinPass?) -> Deferred<Boolean>,
    val delete: (id: String, passes: List<PinPass>) -> Deferred<Boolean>,
    /** Shows the adult channels with the pass, or hides them again without one. */
    val adults: (PinPass?) -> Unit,
) {
    constructor(viewers: Viewers) : this(viewers::use, viewers::delete, { if (it == null) viewers.hideAdults() else viewers.showAdults(it) })
}

/**
 * The profiles, as on the TV: a touch on one uses it, the button beside it leads to what can be done with it, the last ones add another. When
 * the one in use is a child's, all of that asks for its PIN first. One that has a PIN is deleted with it, from any of them, but is given
 * another one from an adult's, with the PIN of that one: the former may be forgotten. An adult's gets one, the first too, with its own or that of another adult's, as soon as one has any.
 *
 * The adult channels are shown from here too, by the PIN of the profile, made first when it has none; a child's is not offered it. [onClose]
 * is null beside the menu of the settings. [who] is whether the app asks who watches, offered from two profiles.
 */
@Composable
internal fun ProfilesScreen(viewer: Viewer, source: ProfilesSource, changes: ProfileChanges, onClose: (() -> Unit)?, modifier: Modifier = Modifier) {
    val current = viewer.profile
    // Null until they are read: who has a PIN decides what is asked, and nothing is offered before that.
    val read = remember(source) { source.all }.collectAsState(null)
    val profiles by remember(read) { derivedStateOf { read.value.orEmpty() } }
    var step by remember { mutableStateOf<Step?>(null) }
    var told by remember { mutableStateOf<Told?>(null) }
    val scope = rememberCoroutineScope()
    // The first PIN being made.
    var creating by remember { mutableStateOf<Job?>(null) }
    OnDeparture {
        if (current.isChild || (step !is Step.Editing && step !is Step.Naming)) step = null
        creating?.cancel()
    }
    // As they are now: one may have been given its PIN in here.
    fun now(profile: ViewerProfile) = profiles.firstOrNull { it.id == profile.id } ?: profile
    // Asked for here: a screen left at once would never start it.
    fun <T> save(change: Deferred<T>, isMade: (T) -> Boolean, done: Told?, failure: StringResource, then: () -> Unit) {
        step = null
        told = null
        scope.launch {
            val isDone = isMade(change.await())
            told = if (isDone) done else Told(failure, isFailure = true)
            if (isDone) then()
        }
    }
    fun save(change: Deferred<Boolean>, done: Told? = null, failure: StringResource = Res.string.profiles_failed, then: () -> Unit = {}) = save(change, { it }, done, failure, then)
    fun add(change: Deferred<ProfileCreation>, then: () -> Unit = {}) = save(change, { it.isMade }, done = null, Res.string.profiles_failed, then)
    fun go(wanted: Wanted, passes: List<PinPass>) {
        val pass = passes.firstOrNull { it.profileId == current.id }
        when (wanted) {
            is Wanted.Use -> save(changes.use(wanted.id, pass), failure = Res.string.profiles_not_changed)
            is Wanted.Adults -> if (pass != null) { step = null; changes.adults(pass) } else step = Step.CreatingPin(passes)
            is Wanted.Rename, is Wanted.Add -> step = Step.Naming(wanted, pass)
            is Wanted.Delete -> step = Step.Deleting(wanted.profile, passes)
            is Wanted.GivePin -> step = Step.GivingPin(wanted, passes)
            is Wanted.ClearPin ->
                save(source.clearPin(wanted.profile.id, passes.firstOrNull { it.profileId == wanted.profile.id }), Told(Res.string.profiles_pin_removed))
            is Wanted.Cap -> step = Step.Capping(wanted.profile, pass)
            is Wanted.EnterVault -> Unit
        }
    }
    fun ask(wanted: Wanted, passes: List<PinPass> = emptyList()) {
        val next = pinToAsk(wanted, current, profiles, passes.mapTo(HashSet()) { it.profileId })
        if (next == null) go(wanted, passes) else step = Step.Unlocking(wanted, next, passes)
    }
    // The adults' profiles without a PIN let anyone past that of the child's. That of the one in use last: each one after the first asks for the PIN of one that has one.
    fun advise(without: List<ViewerProfile>) {
        if (step == null) without.firstOrNull()?.let { step = Step.Advising(it, without.drop(1)) }
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        onClose?.let { Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = it), contentAlignment = Alignment.CenterStart) { BackLabel() } }
        BasicText(stringResource(Res.string.profiles_title), style = text(22, CadranColors.Text, FontWeight.ExtraBold), modifier = Modifier.semantics { heading() })
        told?.let { BasicText(stringResource(it.text), style = text(15, if (it.isFailure) ERROR else CadranColors.Text), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        profiles.forEach { profile ->
            key(profile.id) {
                ProfileRow(profile, profile.id == current.id, onUse = { if (profile.id == current.id) onClose?.invoke() else ask(Wanted.Use(profile.id)) }, onEdit = { step = Step.Editing(profile) })
            }
        }
        if (read.value != null) FlowRow(Modifier.padding(top = 8.dp), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(8.dp)) {
            GuideButton(stringResource(Res.string.profiles_add), isMain = true) { ask(Wanted.Add(isChild = false)) }
            GuideButton(stringResource(Res.string.profiles_add_child), isMain = false) { ask(Wanted.Add(isChild = true)) }
            if (!current.isChild) GuideButton(stringResource(if (viewer.adults != null) Res.string.profiles_adults_hide else Res.string.profiles_adults_show), isMain = false) {
                if (viewer.adults != null) changes.adults(null) else ask(Wanted.Adults)
            }
        }
    }
    val close = { step = null }
    when (val at = step) {
        null -> Unit
        // One PIN may follow another: each has its field.
        is Step.Unlocking -> key(at) {
            PinSheet(
                remember { source.pin(at.profile.id) },
                onRight = { if (step === at) ask(at.wanted, at.passes + it) },
                onCancel = { if (step === at) step = null },
                whose = at.profile.takeIf { it.id != current.id }?.let { profileDisplayName(it.name) },
            )
        }
        is Step.Editing -> Sheet(close) { m ->
            EditPanel(
                at.profile,
                onRename = { ask(Wanted.Rename(at.profile)) },
                onPin = { ask(Wanted.GivePin(at.profile)) }.takeIf { !current.isChild || at.profile.id == current.id },
                onClearPin = { ask(Wanted.ClearPin(at.profile)) }.takeIf { !current.isChild && !at.profile.isChild && at.profile.hasPin },
                // One without a PIN would be given one first, which no child's profile does.
                onCap = { ask(Wanted.Cap(at.profile)) }.takeIf { !current.isChild || at.profile.hasPin },
                // Never the last one of an adult.
                onDelete = { ask(Wanted.Delete(at.profile)) }.takeIf { profiles.any { it.id != at.profile.id && !it.isChild } },
                m,
            )
        }
        is Step.Deleting -> Sheet(close) { m ->
            DeletePanel(
                at.profile,
                onDelete = { save((if (at.profile.id == current.id) changes.delete else source.delete)(at.profile.id, at.passes), failure = Res.string.profiles_not_deleted) }, onCancel = close, m,
            )
        }
        is Step.Naming -> NameSheet(
            nameQuestion(at.wanted),
            onSave = { name ->
                val wanted = at.wanted
                when {
                    name == null -> Unit
                    wanted is Wanted.Rename -> save(source.rename(wanted.profile.id, name, at.pass))
                    wanted is Wanted.Add && wanted.isChild -> step = Step.NamedChild(name, at.pass)
                    else -> add(source.create(name, null, at.pass))
                }
            },
            onCancel = close,
        )
        is Step.NamedChild -> Sheet(close) { m ->
            NewPinPanel(
                stringResource(Res.string.pin_new),
                onSave = { pin -> add(source.create(at.name, pin, at.pass)) { advise(profiles.filter { !it.isChild && !it.hasPin }.sortedBy { it.id == current.id }) } },
                onCancel = close, m,
            )
        }
        is Step.Advising -> Sheet(close) { m ->
            AdvicePanel(at.profile, onMake = { ask(Wanted.GivePin(at.profile, advised = at.others)) }.takeIf { !current.isChild }, onCancel = close, m)
        }
        is Step.GivingPin -> Sheet(close) { m ->
            NewPinPanel(
                stringResource(Res.string.pin_new_of, profileDisplayName(at.wanted.profile.name)),
                onSave = { pin ->
                    val (profile, cap, advised) = at.wanted
                    save(source.setPin(profile.id, pin, at.passes), Told(Res.string.profiles_pin_saved)) {
                        if (cap != null) save(source.cap(profile.id, cap, at.passes.firstOrNull { it.profileId == current.id })) else advise(advised)
                    }
                },
                onCancel = close, m,
            )
        }
        is Step.Capping -> Sheet(close) { m ->
            CapPanel(
                at.profile,
                onChoose = { years ->
                    when {
                        years == at.profile.ratingCap -> step = null
                        years == null || now(at.profile).hasPin -> save(source.cap(at.profile.id, years, at.pass))
                        // Nothing would let it past its limit.
                        else -> ask(Wanted.GivePin(at.profile, years), listOfNotNull(at.pass))
                    }
                },
                m,
            )
        }
        is Step.CreatingPin -> Sheet(close) { m ->
            NewPinPanel(
                stringResource(Res.string.pin_create),
                onSave = { pin ->
                    step = null
                    told = null
                    val created = source.createPin(pin, at.passes)
                    creating = scope.launch { created.await()?.let(changes.adults) ?: run { told = Told(Res.string.profiles_failed, isFailure = true) } }
                },
                onCancel = close, m,
            )
        }
    }
}

/** What became of the last change, over the profiles. */
private class Told(val text: StringResource, val isFailure: Boolean = false)

/** What is still to be given for it. */
private sealed interface Step {
    /** [profile] is the one whose PIN is asked for, after those that gave [passes]. */
    class Unlocking(val wanted: Wanted, val profile: ViewerProfile, val passes: List<PinPass>) : Step
    class Editing(val profile: ViewerProfile) : Step
    class Deleting(val profile: ViewerProfile, val passes: List<PinPass>) : Step
    class Naming(val wanted: Wanted, val pass: PinPass?) : Step
    class CreatingPin(val passes: List<PinPass>) : Step

    /** The child's profile to add still needs its PIN. */
    class NamedChild(val name: String, val pass: PinPass?) : Step

    /** [profile] is to have a PIN too, then [others]. */
    class Advising(val profile: ViewerProfile, val others: List<ViewerProfile>) : Step
    class GivingPin(val wanted: Wanted.GivePin, val passes: List<PinPass>) : Step
    class Capping(val profile: ViewerProfile, val pass: PinPass?) : Step
}

@Composable
private fun ProfileRow(profile: ViewerProfile, isCurrent: Boolean, onUse: () -> Unit, onEdit: () -> Unit) {
    val name = profileDisplayName(profile.name)
    val about = listOfNotNull(
        stringResource(Res.string.profiles_current).takeIf { isCurrent },
        stringResource(Res.string.profiles_child).takeIf { profile.isChild },
        profile.ratingCap?.let { stringResource(Res.string.profiles_cap_now, years(it)) },
    ).joinToString(" · ")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).background(CadranColors.Surface, ROUND)
            .border(1.dp, if (isCurrent) LocalUiAppColors.current.accent else CadranColors.Hairline, ROUND).padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).heightIn(min = 56.dp).selectable(isCurrent, role = Role.RadioButton, onClick = onUse).padding(vertical = 8.dp), Arrangement.Center) {
            BasicText(name, style = text(16, CadranColors.Text, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (about.isNotEmpty()) BasicText(about, style = text(13, CadranColors.TextSecondary))
        }
        // Read aloud, it says which one.
        val spoken = "${stringResource(Res.string.profiles_edit)}, $name"
        Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onEdit).semantics { contentDescription = spoken }.padding(horizontal = 12.dp), Alignment.Center) {
            BasicText(stringResource(Res.string.profiles_edit), style = text(14, LocalUiAppColors.current.accent, FontWeight.Bold))
        }
    }
}

@Composable
private fun nameQuestion(wanted: Wanted) = NameQuestion(
    stringResource(
        when {
            wanted is Wanted.Rename -> Res.string.menu_rename
            wanted is Wanted.Add && wanted.isChild -> Res.string.profiles_add_child
            else -> Res.string.profiles_add
        },
    ),
    subject = null, stringResource(Res.string.profiles_name),
    // The translated name of the first profile: left as it is, it stays translated.
    proposed = (wanted as? Wanted.Rename)?.let { profileDisplayName(it.profile.name) }.orEmpty(),
)

/** What can be done with [profile]: what is null cannot be. Its PIN stays for as long as something needs it. */
@Composable
internal fun EditPanel(
    profile: ViewerProfile, onRename: () -> Unit, onPin: (() -> Unit)?, onClearPin: (() -> Unit)?, onCap: (() -> Unit)?, onDelete: (() -> Unit)?, modifier: Modifier = Modifier,
) = SheetPanel(profileDisplayName(profile.name), modifier) {
    GuideButton(stringResource(Res.string.menu_rename), isMain = false, onRename)
    onPin?.let { GuideButton(stringResource(if (profile.hasPin) Res.string.profiles_pin_change else Res.string.profiles_pin_make), isMain = false, it) }
    onCap?.let { GuideButton(stringResource(Res.string.profiles_cap_now, profile.ratingCap?.let { age -> years(age) } ?: stringResource(Res.string.profiles_cap_none)), isMain = false, it) }
    onClearPin?.let {
        if (profile.ratingCap == null) GuideButton(stringResource(Res.string.profiles_pin_remove), isMain = false, it)
        else BasicText(stringResource(Res.string.profiles_pin_needed), style = text(13, CadranColors.TextSecondary))
    }
    onDelete?.let { GuideButton(stringResource(Res.string.profiles_delete), isMain = false, it) }
}

@Composable
private fun years(age: Int): String = stringResource(Res.string.profiles_cap_years, age)

/** The highest age of the programmes that [profile] watches without its PIN. */
@Composable
internal fun CapPanel(profile: ViewerProfile, onChoose: (Int?) -> Unit, modifier: Modifier = Modifier) = SheetPanel(stringResource(Res.string.profiles_cap), modifier) {
    BasicText(stringResource(Res.string.profiles_cap_help), style = text(13, CadranColors.TextSecondary))
    // One set otherwise is kept among them.
    (listOf(null) + (CAPS + listOfNotNull(profile.ratingCap)).distinct().sorted()).forEach { age ->
        val isChosen = age == profile.ratingCap
        Box(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).border(1.dp, if (isChosen) LocalUiAppColors.current.accent else CadranColors.Hairline, ROUND)
                .selectable(isChosen, role = Role.RadioButton) { onChoose(age) }.padding(horizontal = 12.dp, vertical = 8.dp),
            Alignment.CenterStart,
        ) { BasicText(age?.let { years(it) } ?: stringResource(Res.string.profiles_cap_none), style = text(16, CadranColors.Text, if (isChosen) FontWeight.Bold else FontWeight.Normal)) }
    }
}

/** Those the ratings of the guides come to most often; above the last one, there is nothing left to lock. */
private val CAPS = listOf(6, 10, 12, 14, 16)

/** What [profile], an adult's without a PIN, leaves open; without [onMake], it is to be given one from itself. */
@Composable
internal fun AdvicePanel(profile: ViewerProfile, onMake: (() -> Unit)?, onCancel: () -> Unit, modifier: Modifier = Modifier) =
    SheetPanel(stringResource(Res.string.profiles_advice, profileDisplayName(profile.name)), modifier) {
        BasicText(stringResource(Res.string.profiles_advice_why), style = text(15, CadranColors.TextSecondary))
        if (onMake == null) BasicText(stringResource(Res.string.profiles_advice_there), style = text(15, CadranColors.TextSecondary))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            onMake?.let { GuideButton(stringResource(Res.string.profiles_pin_make), isMain = true, it) }
            GuideButton(stringResource(if (onMake == null) Res.string.guide_close else Res.string.update_later), isMain = false, onCancel)
        }
    }

/** The last question before [profile] goes for good. */
@Composable
internal fun DeletePanel(profile: ViewerProfile, onDelete: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) =
    SheetPanel(stringResource(Res.string.profiles_delete_ask, profileDisplayName(profile.name)), modifier) {
        BasicText(stringResource(Res.string.profiles_delete_what), style = text(15, CadranColors.TextSecondary))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GuideButton(stringResource(Res.string.ask_cancel), isMain = true, onCancel)
            GuideButton(stringResource(Res.string.profiles_delete), isMain = false, onDelete)
        }
    }

private val ROUND = RoundedCornerShape(10.dp)
