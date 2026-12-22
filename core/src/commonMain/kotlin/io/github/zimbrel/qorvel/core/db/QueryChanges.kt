package io.github.zimbrel.qorvel.core.db

import app.cash.sqldelight.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/** Emits at once, then after each write to the tables of this query. */
internal fun Query<*>.changes(): Flow<Unit> = callbackFlow {
    val listener = Query.Listener { trySend(Unit) }
    addListener(listener)
    trySend(Unit)
    awaitClose { removeListener(listener) }
}.conflate()
