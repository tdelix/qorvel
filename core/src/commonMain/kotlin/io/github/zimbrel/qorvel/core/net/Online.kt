package io.github.zimbrel.qorvel.core.net

/**
 * Runs what asks a provider for something, all of it and nothing else: its caller may first close what plays, whose connection may be the
 * only one the account allows, and play again as soon as it returns. It may give up, with a [kotlin.coroutines.cancellation.CancellationException].
 */
typealias Online = suspend (ask: suspend () -> Unit) -> Unit
