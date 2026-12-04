/**
 * Reflective test runner used only by tools/verify/run_core_tests.sh.
 *
 * Not part of the app. It exists so the engine's tests can be executed in a sandbox
 * that has a Kotlin compiler but no Android SDK and no Maven Central access.
 */
object Runner {
    @JvmStatic
    fun main(args: Array<String>) {
        var passed = 0
        var failed = 0
        val failures = mutableListOf<String>()

        for (className in args) {
            val clazz = try {
                Class.forName(className)
            } catch (e: Throwable) {
                failures += "$className : could not load (${e.message})"
                failed++
                continue
            }

            val methods = clazz.declaredMethods
                .filter { it.isAnnotationPresent(org.junit.Test::class.java) }
                .sortedBy { it.name }

            if (methods.isEmpty()) {
                failures += "$className : no @Test methods found"
                failed++
                continue
            }

            for (method in methods) {
                val instance = clazz.getDeclaredConstructor().newInstance()
                method.isAccessible = true
                try {
                    method.invoke(instance)
                    passed++
                    println("  PASS  ${clazz.simpleName}.${method.name}")
                } catch (invocation: java.lang.reflect.InvocationTargetException) {
                    val cause = invocation.targetException ?: invocation
                    failed++
                    val detail = "${clazz.simpleName}.${method.name}"
                    failures += "$detail : ${cause::class.java.simpleName}: ${cause.message}"
                    println("  FAIL  $detail")
                    println("        ${cause.message}")
                } catch (e: Throwable) {
                    failed++
                    failures += "${clazz.simpleName}.${method.name} : ${e.message}"
                    println("  FAIL  ${clazz.simpleName}.${method.name} (${e.message})")
                }
            }
        }

        println()
        println("Tests run: ${passed + failed}, passed: $passed, failed: $failed")
        if (failures.isNotEmpty()) {
            println("Failures:")
            failures.forEach { println("  - $it") }
            System.exit(1)
        }
    }
}
