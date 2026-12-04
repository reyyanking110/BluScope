package kotlinx.coroutines.test.internal

import kotlinx.coroutines.CoroutineDispatcher

/** Placeholder type referenced by the shim's imports; never instantiated. */
internal object ShimTestDispatcher : CoroutineDispatcher() {
    override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
        block.run()
    }
}
