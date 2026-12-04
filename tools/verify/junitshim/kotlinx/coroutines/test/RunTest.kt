package kotlinx.coroutines.test

import kotlinx.coroutines.runBlocking

/**
 * Minimal `runTest` replacement used only by tools/verify/run_core_tests.sh.
 *
 * The real kotlinx-coroutines-test artifact is not available in the sandbox, but the
 * engine's tests only need "run this suspending block to completion and propagate
 * failures". Delays really elapse here (the simulator's tick clock shapes the data it
 * produces), so this is a plain blocking bridge, not a virtual-time scheduler.
 */
fun runTest(block: suspend () -> Unit): Unit = runBlocking { block() }
