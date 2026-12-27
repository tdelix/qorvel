package io.github.zimbrel.qorvel.core.sync

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext

/** [dispatcher], where a test tells what runs in it from what runs elsewhere. */
internal class WatchedDispatcher(private val dispatcher: CoroutineDispatcher) : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) = dispatcher.dispatch(context) {
        isIn.set(true)
        try {
            block.run()
        } finally {
            isIn.set(false)
        }
    }

    companion object {
        val isIn: ThreadLocal<Boolean> = ThreadLocal.withInitial { false }
    }
}
