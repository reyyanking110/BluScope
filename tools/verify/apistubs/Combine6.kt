// 6-ary typed `combine`, matching kotlinx.coroutines' signatures. The bundled coroutines
// jar stops at combine(5) for the typed overloads used here.
package kotlinx.coroutines.flow
import kotlinx.coroutines.CoroutineScope

public fun <T1, T2, T3, T4, T5, T6, R> combine(
    flow: Flow<T1>, flow2: Flow<T2>, flow3: Flow<T3>, flow4: Flow<T4>, flow5: Flow<T5>, flow6: Flow<T6>,
    transform: suspend (T1, T2, T3, T4, T5, T6) -> R,
): Flow<R> = kotlinx.coroutines.flow.flow { }
