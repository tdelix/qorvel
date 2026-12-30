package io.github.zimbrel.qorvel.tv.profiles

import io.github.zimbrel.qorvel.core.profile.ViewerProfile

/**
 * The profile whose PIN is to be asked for next before [wanted], null once there is none: that of [current], the one in use, when it is a
 * child's, or when it answers for that; then that of the one to change when it is asked for. The PINs of the profiles of [given] were given.
 * [all] are the profiles as they are now: one may have been given its PIN since it was shown. What shows the adult channels is not told here.
 */
fun pinToAsk(wanted: Wanted, current: ViewerProfile, all: List<ViewerProfile>, given: Set<String> = emptySet()): ViewerProfile? {
    fun now(profile: ViewerProfile) = all.firstOrNull { it.id == profile.id } ?: profile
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
