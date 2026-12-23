package io.github.zimbrel.qorvel.ui

import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher

/** The main thread of a scene under test: what its effects resume runs on the thread of the test, between two frames, as on a device. */
internal class SceneLoop : CoroutineDispatcher() {
    private val waiting = ConcurrentLinkedQueue<Runnable>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        waiting += block
    }

    fun run() {
        while (true) (waiting.poll() ?: return).run()
    }
}
