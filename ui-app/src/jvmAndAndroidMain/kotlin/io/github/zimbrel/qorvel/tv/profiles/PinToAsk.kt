package io.github.zimbrel.qorvel.tv.profiles

import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.profile.whoGivesPin
import io.github.zimbrel.qorvel.core.profile.whoGivesVault

/**
 * The profile whose PIN is to be asked for next before [wanted], null once there is none: that of [current], the one in use, when it is a
 * child's, or when it answers for that; then that of the one to change when it is asked for. Before a new PIN, it is that of one of those that [whoGivesPin] tells of, and of
 * those that [whoGivesVault] does before a vault comes to this device. The PINs of the profiles of [given] were given. [all] are the profiles as they are now: one may have been given its PIN since it was shown.
 */
fun pinToAsk(wanted: Wanted, current: ViewerProfile, all: List<ViewerProfile>, given: Set<String> = emptySet()): ViewerProfile? {
    fun now(profile: ViewerProfile) = all.firstOrNull { it.id == profile.id } ?: profile
    val its = now(current)
    /** Any of them does: that of the one in use, whom whoever asks is likely to be, or else the first one, its own when it has one. */
    fun oneOf(givers: List<ViewerProfile>): ViewerProfile? =
        if (givers.any { it.id in given }) null else givers.firstOrNull { it.id == its.id } ?: givers.firstOrNull()
    fun giverTo(profile: ViewerProfile): ViewerProfile? = oneOf(whoGivesPin(profile, its, all) ?: listOf(its))
    if (wanted is Wanted.EnterVault) return oneOf(whoGivesVault(all))
    if (wanted is Wanted.GivePin) return giverTo(now(wanted.profile))
    // Its first one is made for them.
    if (wanted is Wanted.Adults && !its.hasPin && !its.isChild) return giverTo(its)
    val isAsked = its.isChild || when (wanted) {
        is Wanted.Adults -> true
        is Wanted.Cap -> wanted.profile.id == its.id && its.ratingCap != null
        else -> false
    }
    val other = when (wanted) {
        is Wanted.Delete -> now(wanted.profile)
        is Wanted.ClearPin -> now(wanted.profile)
        else -> null
    }
    return listOfNotNull(its.takeIf { isAsked }, other?.takeIf { it.hasPin }).firstOrNull { it.id !in given }
}

/**
 * The profile whose PIN is to be given before [wanted] watches, when that is asked as the app opens; null when none is. An adult's that has one
 * asks for its own, the one in use too, which leaves a child's profile as well; the other ones ask for what a change of profile does, hence for nothing when
 * there is no [current].
 */
fun pinToWatch(wanted: ViewerProfile, current: ViewerProfile?, all: List<ViewerProfile>): ViewerProfile? {
    val its = all.firstOrNull { it.id == wanted.id } ?: wanted
    return when {
        its.isWayOut -> its
        current == null || its.id == current.id -> null
        else -> pinToAsk(Wanted.Use(its.id), current, all)
    }
}
