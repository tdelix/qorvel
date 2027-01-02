package io.github.zimbrel.qorvel.core.resume

import io.github.zimbrel.qorvel.core.db.MovieResume

/**
 * Whether the other device that stopped this may be playing it at [now], in milliseconds UTC: one that plays tells where it is every
 * [ResumeRule.WRITE_EVERY_MS]. A date to come is that of a device whose clock is ahead of this one. [HeardElsewhere] knows better of what it heard.
 */
fun MovieResume.mayStillPlayElsewhere(now: Long): Boolean = stoppedOn != null && now - updatedAt < STILL_PLAYING_MS

/** For how long after a device told where it is, it may still be playing. */
internal const val STILL_PLAYING_MS = 60_000L
