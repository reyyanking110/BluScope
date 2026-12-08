# Building BlueScope

## Status: a debug APK has been built and verified

`./gradlew :app:assembleDebug` **succeeds** on a standard GitHub-hosted runner
(JDK 17 + Android SDK 35). Last verified build:

| | |
|---|---|
| Workflow run | https://github.com/reyyanking110/BluScope/actions/runs/48152570006 |
| APK path | `app/build/outputs/apk/debug/app-debug.apk` |
| Size | 18,338,031 bytes |
| SHA-256 | `dec5787e810d8d1e4810025c076f7f5fe93d3db3184a01813f9c852eb3dc4bd1` |
| Package | `dev.bluscope.diagnostics.debug` (versionName `1.0.0-debug`) |
| Launchable | `dev.bluscope.diagnostics.MainActivity` |
| Signing | debug keystore, `CN=Android Debug` |
| min / target / compile SDK | 26 / 35 / 35 |

The artifact is attached to that run as `bluscope-debug-apk`, and CI also commits a
machine-generated report to the `apk-report` branch (`APK_BUILD_REPORT.md`) containing the
hashes, `aapt2` badging, `apksigner` certificate chain, a dex class census and a contents
listing. That exists because artifact blobs are served from Azure and restricted networks
cannot always download them; git objects can be fetched anywhere.

To install:

```bash
# from the workflow run page, download bluscope-debug-apk, unzip, then:
adb install -r app-debug.apk
```

## Why this sandbox cannot build it directly

The development environment has no JDK, no Gradle distribution and no Android SDK, and
`services.gradle.org`, `repo.maven.apache.org` and `dl.google.com` are all firewalled (TCP
connects, then the TLS handshake is reset). Only PyPI, npm and GitHub are reachable. So the
build is delegated to CI, which has the real toolchain.

What *can* be checked locally is checked locally:

```bash
python3 tools/verify_sources.py          # 78 files, syntax/XML/Gradle/imports
KOTLINC=... tools/verify/run_core_tests.sh   # 193 unit tests on a real JVM
ANDROID_JAR=... KOTLINC=... tools/verify/typecheck_android.sh
```

## Defects fixed to reach a green build

The first CI run exposed that `verify_sources.py` and the stub-based typecheck had both been
too permissive. Every item below was a real error from the real toolchain.

### Kotlin compile (`:app:compileDebugKotlin`)

1. `JsonExporter` called `json.encodeToString(JsonElementSerializer, ...)`. `Json.encodeToString`
   has no element overload, and the `JsonElementSerializer` object is **internal** in the
   library. Fixed to `JsonElement.serializer()`.
2. `RssiSparkline` called `Int.coerceIn(Float, Float)` — `AXIS_MIN`/`AXIS_MAX` are `Float`.
3. `Theme.kt` referenced `SignalBlueDark` (it is `BluScopeColors.SignalBlueDark`) and
   `Color.WHITE` — Compose has `Color.White`; there is no `WHITE` constant. 4 sites.
4. `PeerDetailScreen` passed `onExport = onExport`, a parameter that does not exist; the
   screen's local lambda is `exportTo`.
5. `ScanViewModel` used a 6-ary `combine { a, b, c, d, e, f -> }`. kotlinx.coroutines only
   provides **typed overloads for 2..5 flows**; at six the compiler selects the vararg
   overload whose lambda receives `Array<T>`, which cannot be destructured. Split into a
   typed 3-flow combine and a typed 4-flow combine.

### Dagger / Hilt (`:app:hiltJavaCompileDebug`)

6. `BatteryParser`, `DeviceInformationParser`, `CapabilityAnalyzer` and the three exporters
   had no `@Inject` constructor and no provider, yet are injected into
   `DeviceProfileAssembler` and `ExportService`. They are intentionally annotation-free pure
   classes (unit tests construct them directly), so they are now provided in
   `di/TelemetryModule.kt` — pure core, wiring at the edge.
7. `Set<VendorAdapter>` did not match the `@ElementsIntoSet` binding: Kotlin emits
   `Set<? extends VendorAdapter>` in the JVM signature and Dagger keys bindings on that
   signature. Required `@JvmSuppressWildcards` on the injected parameter.

## Earlier defects found by typechecking against a real `android.jar`

These predate the CI setup and were fixed by compiling the Android layer with kotlinc
against a real API-35 `android.jar`:

- `PdfExporter` declared **two companion objects** — Kotlin allows one.
- `AndroidBluetoothRadio` and `AndroidGattProbe` overrode
  `BluetoothGattCallback.onConnectionUpdated`, which **does not exist in the public SDK**
  (it is absent from the entire API-35 `android.jar`). Removed; the connection interval is
  not exposed by the platform and is reported as `null` rather than invented.
- `ClassicDiscovery` assigned `Array<out Parcelable>?` to `Array<ParcelUuid>?`.
- `ScanViewModel` called `coordinator.observePeers(...)`; it lives on `SessionRecorder`.
- `SettingsViewModel` used a non-`val` constructor parameter in a property initializer.
- Three classes injected a bare `Context`; Hilt only binds `@ApplicationContext` /
  `@ActivityContext`.
- **Privacy:** `allowBackup="true"` made `files/exports/` (device addresses, serial numbers,
  firmware versions) eligible for cloud backup. `backup_rules.xml` and
  `data_extraction_rules.xml` now exclude it.

## Remaining work

- **On-device testing is still outstanding.** The APK builds and is structurally verified,
  but no Bluetooth hardware has run against it: GATT reads, Classic discovery, BMS frames
  and PDF pagination are all unexercised on real devices. See `docs/GAP_ANALYSIS.md` Part 4.
- **Release builds are unverified.** `isMinifyEnabled = true` with R8 has never been run;
  only `assembleDebug` is exercised.
- **Instrumentation tests** (`:app:connectedAndroidTest`) need a device or emulator and have
  not run.
- Room schema export (`app/schemas/`) is generated during the CI build; it is not committed
  yet.
