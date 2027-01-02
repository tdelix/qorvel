package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.settings.IS_LIST_PER_SOURCE

/** Whether a child's profile is shown a source. */
enum class ChildAccess {
    SHOWN,

    /** A parent said no, of it or of what was merged with it. */
    REFUSED,

    /** Nobody answered yet. */
    WAITING,
}

/** The profiles and the sources that a device held before it knew what a parent answers. */
class HeldBefore(val profiles: Set<String>, val sources: Set<String>)

/**
 * What the parents answered of the sources of the children, and what was merged since: read each time, for nothing of it is moved nor deleted. The result
 * depends on what was said alone, not on the order it came in.
 */
class ChildSources private constructor(
    private val answers: Map<String, Map<String, OverlayField>>,
    /** What each profile that was settled had by then. */
    private val settled: Map<String, Set<String>>,
    private val sources: Merges,
    private val profiles: Merges,
) {
    /**
     * Whether the child's profile [childId] is shown source [sourceId]. [before] is for a profile that nobody settled: it goes on seeing what it saw, all of it as long as there is no
     * page to answer on ([isListPerSource]).
     */
    fun accessOf(childId: String, sourceId: String, before: HeldBefore?, isListPerSource: Boolean = IS_LIST_PER_SOURCE): ChildAccess {
        val sameSources = sources.groupOf(sourceId)
        val sameProfiles = profiles.groupOf(childId)
        fun saidOf(profileId: String) = sameSources.mapNotNull { answers[profileId]?.get(it) }.filter { it.value != OverlayValue.Cleared }
        fun isAllowed(profileId: String) = saidOf(profileId).any { it.value == SAID }
        fun isNamed(profileId: String) = settled.getValue(profileId).any { it in sameSources }

        val lastYes = answers[childId]?.get(sourceId)?.takeIf { it.value == SAID }?.hlc?.takeIf { at -> lastMergeOf(childId, sourceId).let { it == null || at > it } }
        val isRefused = sameProfiles.flatMap(::saidOf).any { it.value != SAID && (lastYes == null || lastYes <= it.hlc) }
        val others = (sameProfiles - childId).filter { it in settled }
        val isShown = when {
            isRefused -> return ChildAccess.REFUSED
            isAllowed(childId) -> true
            childId in settled -> isNamed(childId)
            others.isNotEmpty() -> others.all { isAllowed(it) || isNamed(it) }
            else -> !isListPerSource || (before != null && childId in before.profiles && sameSources.any { it in before.sources })
        }
        return if (isShown) ChildAccess.SHOWN else ChildAccess.WAITING
    }

    /** When something was last merged with either, whichever way: what was allowed until then does not hold against a refusal. */
    fun lastMergeOf(profileId: String, sourceId: String): Hlc? = listOfNotNull(sources.lastOf(sourceId), profiles.lastOf(profileId)).maxOrNull()

    /**
     * The deleted sources that went into source [sourceId], and whose refusal to profile [childId] a yes to that one, said [at], lifts. None when that would open anything else that is
     * closed, to this child or to one whose profile was merged with it: another device may have merged one of them into another source, about which nobody was asked.
     */
    fun liftedBy(childId: String, sourceId: String, at: Hlc, deletedSources: Set<String>, deletedProfiles: Set<String>): Set<String> {
        val refused = sources.groupOf(sourceId).filterTo(HashSet()) { id -> id != sourceId && id in deletedSources && answers[childId]?.get(id)?.value.let { it != null && it != OverlayValue.Cleared && it != SAID } }
        if (refused.isEmpty()) return refused
        val yes = allowing(childId, setOf(sourceId), at)
        val lifted = allowing(childId, refused + sourceId, at)
        val opens = (profiles.groupOf(childId) - deletedProfiles).any { profileId ->
            (sources.groupOf(sourceId) - deletedSources).any { id ->
                (profileId != childId || id != sourceId) && yes.accessOf(profileId, id, before = null, isListPerSource = true) != lifted.accessOf(profileId, id, before = null, isListPerSource = true)
            }
        }
        return if (opens) emptySet() else refused
    }

    private fun allowing(childId: String, sourceIds: Set<String>, at: Hlc) = ChildSources(
        answers + (childId to answers[childId].orEmpty() + sourceIds.associateWith { OverlayField(OverlayRecord.ChildAnswers(childId).encode(), fieldOf(it), SAID, at) }), settled, sources, profiles,
    )

    /** Every source that anything is said of here. Nothing is known of any other one: they are all shown to a profile, or none is. */
    fun sources(): Set<String> = answers.values.flatMapTo(HashSet()) { it.keys } + settled.values.flatten() + sources.ids

    /** Whether anything tells that [profileId] itself was settled. */
    fun isMarked(profileId: String): Boolean = profileId in settled

    /** The same of [profileId], or of any profile that it was merged with. */
    fun isSettled(profileId: String): Boolean = profiles.groupOf(profileId).any(::isMarked)

    companion object {
        /** From [fields], those of any record. */
        fun of(fields: Collection<OverlayField>): ChildSources {
            val answers = HashMap<String, HashMap<String, OverlayField>>()
            val settled = HashMap<String, Set<String>>()
            val sources = Merges()
            val profiles = Merges()
            fields.forEach { field ->
                when (val record = OverlayRecord.decode(field.recordId)) {
                    is OverlayRecord.ChildAnswers ->
                        if (field.field == SOURCES_SET) settled[record.childId] = namedIn(field) else sourceOf(field.field)?.let { answers.getOrPut(record.childId) { HashMap() }[it] = field }
                    is SharedRecord.SourceTwins -> sources.add(record.sourceId, field)
                    is SharedRecord.ProfileTwins -> profiles.add(record.profileId, field)
                    else -> Unit
                }
            }
            return ChildSources(answers, settled, sources, profiles)
        }

        /** The field that tells what a parent answered of [sourceId]. */
        fun fieldOf(sourceId: String): String = OverlayPath.encode(ALLOWED, sourceId)

        /** That the child's profile [childId] is settled, and goes on seeing [sources]: any answer is later. Two devices that say it at once end up with the same. */
        fun markOf(childId: String, sources: Set<String>): OverlayField {
            require(sources.isNotEmpty()) { "It would name nothing" }
            return OverlayField(OverlayRecord.ChildAnswers(childId).encode(), SOURCES_SET, OverlayValue.Text(OverlayPath.encode(sources.sorted())), NO_CLOCK)
        }

        private fun sourceOf(field: String): String? = OverlayPath.decode(field).takeIf { it.size == 2 && it[0] == ALLOWED }?.get(1)?.takeIf { fieldOf(it) == field }

        /** One that is not written as it is to be names nothing: what nobody answered is closed. */
        private fun namedIn(mark: OverlayField): Set<String> {
            val text = (mark.value as? OverlayValue.Text)?.value
            return if (text.isNullOrEmpty() || mark.hlc != NO_CLOCK) emptySet() else OverlayPath.decode(text).toSet()
        }

        private const val ALLOWED = "allowed"

        /** The clock value of the marks that name sources: any other write is later. */
        private val NO_CLOCK = Hlc(physicalMillis = 0, counter = 0, deviceId = "")
    }
}

/** Which ones were merged with one another. */
private class Merges {
    private class Merge(val one: String, val other: String, val at: Hlc)

    private val of = HashMap<String, MutableList<Merge>>()

    /** Those merged with another one. */
    val ids: Set<String> get() = of.keys

    /** [said], a field of what is kept of the twins of [staying]. */
    fun add(staying: String, said: OverlayField) {
        val gone = SharedRecord.mergedOf(said.field)?.takeIf { said.value == SAID } ?: return
        val merge = Merge(staying, gone, said.hlc)
        listOf(staying, gone).forEach { of.getOrPut(it) { mutableListOf() } += merge }
    }

    /** [id] and all that was merged with it, either way, however far. */
    fun groupOf(id: String): Set<String> {
        val group = linkedSetOf(id)
        val left = ArrayDeque(group)
        while (left.isNotEmpty()) of[left.removeFirst()].orEmpty().forEach { merge -> listOf(merge.one, merge.other).forEach { if (group.add(it)) left += it } }
        return group
    }

    /** The last of these merges, null without any. */
    fun lastOf(id: String): Hlc? = groupOf(id).flatMap { of[it].orEmpty() }.maxOfOrNull { it.at }
}

/** That a child's profile was settled, and the sources it had by then. */
const val SOURCES_SET = "sources_set"
