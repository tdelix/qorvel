package io.github.zimbrel.qorvel.tv.work

import android.os.Process
import kotlinx.coroutines.CoroutineDispatcher
import kotlin.coroutines.CoroutineContext

/**
 * Runs on the threads of [delegate], each at the priority of what the viewer does not wait for as long as it does: on a
 * box of few cores, the picture and the screen go first.
 */
class BehindTheScreen(private val delegate: CoroutineDispatcher) : CoroutineDispatcher() {

    override fun dispatch(context: CoroutineContext, block: Runnable) = delegate.dispatch(context) {
        val thread = Process.myTid()
        val usual = Process.getThreadPriority(thread)
        Process.setThreadPriority(thread, Process.THREAD_PRIORITY_BACKGROUND)
        try {
            block.run()
        } finally {
            // The thread goes back to the others.
            Process.setThreadPriority(thread, usual)
        }
    }
}
