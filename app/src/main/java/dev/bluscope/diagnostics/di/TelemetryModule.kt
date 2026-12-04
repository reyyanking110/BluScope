package dev.bluscope.diagnostics.di

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.ElementsIntoSet
import dev.bluscope.diagnostics.bluetooth.AndroidGattProbe
import dev.bluscope.diagnostics.bluetooth.GattProbe
import dev.bluscope.diagnostics.vendor.AppleAdapter
import dev.bluscope.diagnostics.vendor.RuuviAdapter
import dev.bluscope.diagnostics.vendor.VendorAdapter
import dev.bluscope.diagnostics.vendor.XiaomiAdapter
import javax.inject.Singleton

/**
 * Wiring for the telemetry stack: GATT probing and vendor adapters.
 *
 * Vendor adapters are a Hilt multibinding set so adding a new decoder is a one-line change
 * here and nothing else in the app needs to know about it. The set is intentionally small
 * and explicit: an adapter is only registered when its layout is implemented, never as a
 * placeholder.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class TelemetryBindings {

    @Binds
    @Singleton
    abstract fun bindGattProbe(impl: AndroidGattProbe): GattProbe
}

@Module
@InstallIn(SingletonComponent::class)
object VendorModule {

    @Provides
    @ElementsIntoSet
    fun provideVendorAdapters(): Set<VendorAdapter> = setOf(
        AppleAdapter(),
        XiaomiAdapter(),
        RuuviAdapter(),
    )
}
