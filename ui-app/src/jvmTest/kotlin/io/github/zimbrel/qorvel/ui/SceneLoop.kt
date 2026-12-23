package io.github.zimbrel.qorvel.ui

import java.lang.reflect.InvocationTargetException
import java.util.concurrent.ConcurrentLinkedQueue
import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/** What the effects of a scene under test resume: run by the test between two frames, on its own thread, as on a device. */
internal class SceneLoop : CoroutineDispatcher() {
    private val waiting = ConcurrentLinkedQueue<Runnable>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        waiting += block
    }

    fun run() {
        while (true) (waiting.poll() ?: return).run()
    }
}

/** Runs each test on the main thread of the desktop, where Compose applies the changes of state: from another one, both go through the scene at once. */
internal class OnMainThread : TestRule {
    override fun apply(base: Statement, description: Description) = object : Statement() {
        override fun evaluate() = try {
            SwingUtilities.invokeAndWait { base.evaluate() }
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
    }
}
