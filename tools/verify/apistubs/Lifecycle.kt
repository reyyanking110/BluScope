// Stand-ins for androidx.lifecycle / hilt-navigation-compose (Google Maven unreachable).
package androidx.lifecycle

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers

abstract class ViewModel {
    internal val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    protected open fun onCleared() {}
    fun clear() { onCleared(); scope.coroutineContext[Job]?.cancel() }
}

val ViewModel.viewModelScope: CoroutineScope get() = scope

class SavedStateHandle {
    private val map = mutableMapOf<String, Any?>()
    operator fun <T> get(key: String): T? { @Suppress("UNCHECKED_CAST") return map[key] as T? }
    operator fun <T> set(key: String, value: T) { map[key] = value }
    fun contains(key: String): Boolean = map.containsKey(key)
}
