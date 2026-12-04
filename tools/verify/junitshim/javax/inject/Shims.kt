package javax.inject

/**
 * Minimal javax.inject surface, used only by tools/verify/run_core_tests.sh.
 *
 * Android builds get the real artifact from Maven Central via Gradle. These declarations
 * exist so classes annotated with @Inject/@Singleton can be compiled and linked in a
 * sandbox with no artifact repository access. They carry no behaviour — the annotations
 * are read by Dagger at build time, which is not part of this verification path.
 */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CONSTRUCTOR, AnnotationTarget.FUNCTION, AnnotationTarget.FIELD)
annotation class Inject

@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS)
annotation class Singleton

@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
annotation class Named(val value: String = "")

@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.ANNOTATION_CLASS)
annotation class Qualifier
