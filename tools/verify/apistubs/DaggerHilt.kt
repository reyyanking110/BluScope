package dagger.hilt
@Retention(AnnotationRetention.RUNTIME) @Target(AnnotationTarget.CLASS) annotation class InstallIn(val value: kotlin.reflect.KClass<*>)
