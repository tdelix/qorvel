package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.db.SourceLists
import io.github.zimbrel.qorvel.core.profile.PinPass
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update

/**
 * The lists of every source that a profile may be shown: [read] once for all the screens that follow them at the same time, and let go of when none does. The one shown is read at once, the
 * others once it is asked for them, as [read] is told.
 */
internal class SharedLists(private val scope: CoroutineScope, private val read: suspend (profileId: String, adults: PinPass?, areOthersAsked: Flow<Boolean>) -> Flow<SourceLists>) {
    private class Shared(val viewer: Pair<String, PinPass?>, val lists: Flow<Result<SourceLists>>)

    private var shared: Shared? = null

    /** How many need the others now: a new reading finds out by itself whether anyone still does. */
    private val asking = MutableStateFlow(0)

    /** The others are read as well, as long as this runs. */
    suspend fun askForOthers(): Nothing = try {
        asking.update { it + 1 }
        awaitCancellation()
    } finally {
        asking.update { it - 1 }
    }

    /**
     * Fails for each of them as the reading does: it starts again once none is left, for whoever tries again. The lists of the other sources are asked for from the first
     * one that [needsOthers] on.
     */
    fun follow(profileId: String, adults: PinPass?, needsOthers: (SourceLists) -> Boolean = { false }): Flow<SourceLists> = flow {
        var isAsking = false
        try {
            emitAll(of(profileId to adults).map { it.getOrThrow() }.onEach { its ->
                if (!isAsking && needsOthers(its)) {
                    isAsking = true
                    asking.update { it + 1 }
                }
            })
        } finally {
            if (isAsking) asking.update { it - 1 }
        }
    }

    @Synchronized
    private fun of(viewer: Pair<String, PinPass?>): Flow<Result<SourceLists>> = (shared?.takeIf { it.viewer == viewer } ?: Shared(
        viewer,
        flow { emitAll(read(viewer.first, viewer.second, asking.map { it > 0 })) }.map { Result.success(it) }.catch { emit(Result.failure(it)) }
            .shareIn(scope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 1),
    ).also { shared = it }).lists
}
