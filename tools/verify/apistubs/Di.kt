// Minimal stand-ins for javax.inject + dagger/hilt annotations.
// Enough for kotlinc to typecheck the Android platform layer without the real
// Dagger artifact (which lives on Maven Central and is unreachable here).
package javax.inject

@Retention(AnnotationRetention.RUNTIME) @Target(AnnotationTarget.CONSTRUCTOR, AnnotationTarget.FIELD, AnnotationTarget.FUNCTION, AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.PROPERTY)
annotation class Inject
@Retention(AnnotationRetention.RUNTIME) @Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class Singleton
@Retention(AnnotationRetention.RUNTIME) @Target(AnnotationTarget.ANNOTATION_CLASS)
annotation class Qualifier
@Retention(AnnotationRetention.RUNTIME) @Target(AnnotationTarget.CLASS)
annotation class Named(val value: String)
