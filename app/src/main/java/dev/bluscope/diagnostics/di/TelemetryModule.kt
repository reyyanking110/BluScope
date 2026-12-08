package dev.bluscope.diagnostics.di

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.ElementsIntoSet
import dev.bluscope.diagnostics.bluetooth.AndroidGattProbe
import dev.bluscope.diagnostics.bluetooth.GattProbe
import dev.bluscope.diagnostics.capability.CapabilityAnalyzer
import dev.bluscope.diagnostics.export.CsvExporter
import dev.bluscope.diagnostics.export.JsonExporter
import dev.bluscope.diagnostics.export.PdfExporter
import dev.bluscope.diagnostics.gatt.BatteryParser
import dev.bluscope.diagnostics.gatt.DeviceInformationParser
import dev.bluscope.diagnostics.vendor.AppleAdapter
import dev.bluscope.diagnostics.vendor.RuuviAdapter
import dev.bluscope.diagnostics.vendor.VendorAdapter
import dev.bluscope.diagnostics.vendor.XiaomiAdapter
import javax.inject.Singleton

/**
 * Wiring for the telemetry stack: GATT probing, the parsers it feeds, and vendor adapters.
 *
 * The parsers and exporters are deliberately *not* annotated with `@Inject` in their own
 * files: they are pure, deterministic, testable classes with no dependencies, and unit
 * tests construct them directly (`BatteryParser()`, `CapabilityAnalyzer()`), which is what
 * keeps them free of framework concerns. This module is therefore the single place that
 * says how they enter the object graph — the standard "pure core, wiring at the edge"
 * arrangement.
 *
 * Vendor adapters are a Hilt multibinding set so adding a decoder is a one-line change
 * here and nothing else in the app needs to know about it. An adapter is only registered
 * when its layout is implemented, never as a placeholder.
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

@Module
@InstallIn(SingletonComponent::class)
object TelemetryParsersModule {

    @Provides
    @Singleton
    fun provideBatteryParser(): BatteryParser = BatteryParser()

    @Provides
    @Singleton
    fun provideDeviceInformationParser(): DeviceInformationParser = DeviceInformationParser()

    /** Stateless; the default [dev.bluscope.diagnostics.bms.BmsDetector] is correct. */
    @Provides
    @Singleton
    fun provideCapabilityAnalyzer(): CapabilityAnalyzer = CapabilityAnalyzer()
}

@Module
@InstallIn(SingletonComponent::class)
object ExportersModule {

    // Rendered on demand; holding one instance is harmless and avoids re-allocating the
    // PdfDocument paint state for every export.
    @Provides
    @Singleton
    fun provideJsonExporter(): JsonExporter = JsonExporter()

    @Provides
    @Singleton
    fun provideCsvExporter(): CsvExporter = CsvExporter()

    @Provides
    @Singleton
    fun providePdfExporter(): PdfExporter = PdfExporter()
}
