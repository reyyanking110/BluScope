package dev.bluscope.diagnostics.di

import android.content.Context
import androidx.room.Room
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.bluscope.diagnostics.bluetooth.AndroidBluetoothRadio
import dev.bluscope.diagnostics.bluetooth.BluetoothRadio
import dev.bluscope.diagnostics.core.signal.LinkAnalyzer
import dev.bluscope.diagnostics.data.db.BluScopeDao
import dev.bluscope.diagnostics.data.db.BluScopeDatabase
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Long-lived scope for work that must outlive any single screen (scanning, flushing). */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

/**
 * Interface bindings. These must be in an abstract module — `@Provides` cannot bind an
 * interface to an implementation without an explicit lambda, and `@Binds` is the
 * idiomatic (and zero-overhead) form.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class BindingsModule {

    @Binds
    @Singleton
    abstract fun bindBluetoothRadio(impl: AndroidBluetoothRadio): BluetoothRadio
}

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): BluScopeDatabase =
        Room.databaseBuilder(context, BluScopeDatabase::class.java, BluScopeDatabase.NAME)
            .fallbackToDestructiveMigrationOnDowngrade()
            .build()

    @Provides
    fun provideDao(database: BluScopeDatabase): BluScopeDao = database.dao()

    @Provides
    @Singleton
    @ApplicationScope
    fun provideApplicationScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    @Singleton
    fun provideLinkAnalyzer(): LinkAnalyzer = LinkAnalyzer()
}
