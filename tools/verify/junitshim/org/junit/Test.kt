package org.junit

/**
 * Marker for a runnable test method, matching JUnit 4's @Test contract closely enough
 * for tools/verify/run_core_tests.sh to discover and execute it reflectively.
 */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
annotation class Test(
    val expected: kotlin.reflect.KClass<out Throwable> = Throwable::class,
)
