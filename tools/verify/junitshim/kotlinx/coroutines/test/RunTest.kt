package kotlinx.coroutines.test

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.internal.ShimTestDispatcher

/**
 * Minimal `runTest` replacement used only by tools/verify/run_core_tests.sh.
 *
 * The real kotlinx-coroutines-test artifact is not available in the sandbox, but the
 * engine's tests only need "run this suspending block to completion and propagate
 * failures". Delays are really elapsed here (the simulator's tick clock matters to the
 * data it produces), so this is a plain blocking bridge, not a virtual-time scheduler.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun runTest(block: suspend () -> Unit) {
    var failure: Throwable? = null
    kotlinx.coroutines.runBlocking {
        try {
            block()
        } catch (t: Throwable) {
            failure = t
            throw t
        }
    }
    failure?.let { throw it }
}

/** Present for source compatibility with tests that name the dispatcher. */
val StandardTestDispatcher: CoroutineDispatcher get() = Dispatchers.Default
