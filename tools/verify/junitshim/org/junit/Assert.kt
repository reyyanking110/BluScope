package org.junit

/**
 * Minimal stand-in for JUnit 4's Assert, used by tools/verify/run_core_tests.sh.
 *
 * The Android toolchain normally supplies real JUnit from Maven Central. This shim exists
 * so the pure-Kotlin engine can still be compiled AND executed in environments where only
 * a Kotlin compiler is available. Semantics mirror JUnit 4: every failure throws
 * [AssertionError] with a message that includes the actual value.
 */
object Assert {

    @JvmStatic
    fun fail(message: String): Nothing = throw AssertionError(message)

    @JvmStatic
    fun assertTrue(condition: Boolean) {
        if (!condition) throw AssertionError("expected true but was false")
    }

    @JvmStatic
    fun assertTrue(message: String, condition: Boolean) {
        if (!condition) throw AssertionError(message)
    }

    @JvmStatic
    fun assertFalse(condition: Boolean) {
        if (condition) throw AssertionError("expected false but was true")
    }

    @JvmStatic
    fun assertFalse(message: String, condition: Boolean) {
        if (condition) throw AssertionError(message)
    }

    @JvmStatic
    fun assertNotNull(actual: Any?) {
        if (actual == null) throw AssertionError("expected non-null but was null")
    }

    @JvmStatic
    fun assertNotNull(message: String, actual: Any?) {
        if (actual == null) throw AssertionError(message)
    }

    @JvmStatic
    fun assertNull(actual: Any?) {
        if (actual != null) throw AssertionError("expected null but was <$actual>")
    }

    @JvmStatic
    fun assertNull(message: String, actual: Any?) {
        if (actual != null) throw AssertionError("$message (was <$actual>)")
    }

    @JvmStatic
    fun assertEquals(expected: Any?, actual: Any?) {
        assertEquals(null, expected, actual)
    }

    @JvmStatic
    fun assertEquals(message: String?, expected: Any?, actual: Any?) {
        if (expected != actual) {
            throw AssertionError(
                (message?.let { "$it. " } ?: "") + "expected:<$expected> but was:<$actual>",
            )
        }
    }

    @JvmStatic
    fun assertEquals(expected: Long, actual: Long) {
        if (expected != actual) {
            throw AssertionError("expected:<$expected> but was:<$actual>")
        }
    }

    @JvmStatic
    fun assertEquals(expected: Int, actual: Int) {
        if (expected != actual) {
            throw AssertionError("expected:<$expected> but was:<$actual>")
        }
    }

    @JvmStatic
    fun assertEquals(expected: Double, actual: Double, delta: Double) {
        if (kotlin.math.abs(expected - actual) > delta) {
            throw AssertionError("expected:<$expected> but was:<$actual> (delta $delta)")
        }
    }

    @JvmStatic
    fun assertEquals(message: String, expected: Double, actual: Double, delta: Double) {
        if (kotlin.math.abs(expected - actual) > delta) {
            throw AssertionError("$message: expected:<$expected> but was:<$actual> (delta $delta)")
        }
    }

    @JvmStatic
    fun assertEquals(expected: Float, actual: Float, delta: Float) {
        if (kotlin.math.abs(expected - actual) > delta) {
            throw AssertionError("expected:<$expected> but was:<$actual> (delta $delta)")
        }
    }
}
