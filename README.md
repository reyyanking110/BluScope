# BlueScope

A real Bluetooth diagnostics engine for Android — not a UI mock. BlueScope collects
signal data from live BLE scans, models the link physics, and **explains** what it finds
in language an operator can act on.

The point of difference is explainability: every verdict is a `DiagnosticFinding` that
carries its own evidence (the numbers that produced it) and a remediation step. Nothing
is a black box, and nothing is fabricated when data is missing.

---

## What it actually does

| Capability | How |
|---|---|
| Signal smoothing | EMA with median-based outlier damping (`RssiFilter`) |
| Range estimation | Inverted log-distance path loss, with a ±1σ confidence band |
| Fade detection | Least-squares slope in dB/min, guarded by a minimum time span |
| Packet loss | Expected-vs-observed advertisement frames, **attributed correctly** |
| Throughput ceiling | First-principles connection-event model (interval × payload) |
| Interference | RSSI jitter plus the strong-signal-but-lossy signature |
| GATT probing | Real `connectGatt`, MTU negotiation, service discovery, **per-characteristic reads** |
| Battery diagnostics | Battery Service (0x180F/0x2A19) + Battery Power State (0x2A1A) |
| Device information | Device Information Service (0x180A), including System ID and PnP ID |
| Bluetooth Classic | BR/EDR discovery + SDP profile enumeration |
| Capability analysis | Four-state model: verified / present-not-read / absent / unverified |
| BMS diagnostics | Xiaoxiang/JBD and Daly frame decoders with strict validation |
| Vendor telemetry | Adapter framework; Ruuvi RAWv2 fully decoded |
| Exports | JSON (schema v1), CSV (RFC 4180), PDF (platform `PdfDocument`) |

### The detail that most tools get wrong

A passive BLE scan does not hear every advertisement. Balanced scan mode listens roughly
half the time, low-power about a tenth. If you naively compare observed frames against
the advertised interval, **you will report a perfectly healthy device as 50% lossy**.

BlueScope carries the scan profile's duty cycle through to `PacketLossEstimator` and only
attributes a shortfall to the radio link when the scanner was genuinely listening. Below
that threshold it says so, in the finding's own text:

> *"Scanner duty cycle is 10% — most of this shortfall is the phone not listening, not
> the radio link."*

The same honesty applies to distance: RSSI ranging is a directional estimate, so the UI
shows a range band and labels it as an estimate.

---

## What BlueScope refuses to do

This is the part that matters most, and it is enforced in code rather than promised in a
readme.

**It will not invent battery voltage, current, temperature or capacity.** The SIG Battery
Service defines exactly one value — a uint8 percentage. Those other metrics are reported
only when a vendor characteristic actually carries them. `BatteryParser.assemble()` has no
way to synthesise them; the fields are simply null.

**It will not decode undocumented vendor formats.** Apple and Xiaomi proximity-pairing
payloads are not published. The community byte offsets floating around differ by product
generation and firmware, so `AppleAdapter` and `XiaomiAdapter` identify the vendor, surface
the raw payload for human comparison, and report `Confidence.IDENTIFIED_ONLY` — no number.
The one adapter that does decode (`RuuviAdapter`) implements a format with a published
specification.

**It will not guess at a BMS protocol.** `BmsDetector` needs a frame that passes structural
validation, or an explicit vendor name match. An unknown battery device returns
`BmsProtocol.UNKNOWN` and no telemetry.

**It will not present max/min cell voltage as a cell table.** The Daly frame carries only
two voltages; `DalyDecoder` leaves `cellVoltagesVolts` empty and says why, rather than
reporting a 16-cell pack as two cells.

**It will not claim a capability it has not verified.** `CapabilityState.SUPPORTED_AND_READ`
requires an actual read. A device that advertises a battery service but was never connected
is `PRESENT_NOT_READ`; one that was enumerated and lacks the service is `ABSENT`. Only the
first is ever shown as verified.

Every value additionally carries a `Provenance` (measured / advertised / estimated /
inferred), which the UI renders as a chip and every export preserves.

## Architecture

```
core/model        Pure data. No Android imports.
core/signal       The engine: filters, estimators, analyzer. Pure Kotlin, deterministic.
gatt/             Bounds-checked byte reader, Battery + Device Information parsers.
vendor/           Vendor adapter framework (and the one published decoder).
bms/              BMS protocol model, frame decoders, conservative detector.
capability/       Capability analyzer with the four-state verification model.
export/           Shared ReportData, JSON/CSV/PDF exporters, file service.
bluetooth/        Radio seam, LE scan, Classic discovery, GATT probe.
data/             Session lifecycle, batched persistence, profile assembly, settings.
simulation/       Physically-modelled stand-in radio (see below).
ui/               Compose screens, theme, components.
```

Three deliberate design choices:

**1. The engine is a pure function of observation → analysis.**
`LinkAnalyzer.analyze(observation, dutyCycle)` has no clock, no I/O, no Android types. The
entire diagnostic brain runs under plain JVM unit tests. This is what makes the project
verifiable.

**2. The radio is a seam, not a singleton reached for from UI.**
`BluetoothRadio` is a two-method interface. `AndroidBluetoothRadio` is the only file that
touches `BluetoothGatt`. Everything else depends on the interface.

**3. The simulator is physics, not a mock.**
`SimulatedRadio` derives each peer's RSSI from the *same* path-loss equation the analyzer
inverts, then adds Gaussian measurement noise, slow multipath fading, and duty-cycle
behaviour that mirrors the real scan profiles. The tests use it to close the loop: if the
distance estimator cannot recover the simulated ground truth, one of the two is wrong.

---

## Building

Requires JDK 17+ and the Android SDK (compileSdk 35).

```bash
echo "sdk.dir=$HOME/Android/Sdk" > local.properties   # once, never committed
./gradlew :app:assembleDebug      # build
./gradlew :app:testDebugUnitTest  # JVM unit tests
./gradlew :app:connectedAndroidTest  # on-device tests
```

The debug APK lands at `app/build/outputs/apk/debug/app-debug.apk` with the package id
`dev.bluscope.diagnostics.debug`.

> **No APK has been produced from this repository's development environment.** Gradle,
> Maven Central and Google Maven are all firewalled there, so `assembleDebug` fails at the
> Gradle wrapper download. See [docs/BUILD_NOTES.md](docs/BUILD_NOTES.md) for the exact
> failure, the five compile errors and two Dagger wiring errors that were found and fixed by
> typechecking against a real `android.jar`, and the Android Studio troubleshooting list.

Stack: Kotlin 2.0.21 · Compose (BOM 2024.10.01) · Hilt 2.52 · Room 2.6.1 ·
AGP 8.7.3 · minSdk 26 / targetSdk 35.

---

## Verification without Android

The Android toolchain is not always available. Two tools close that gap, both checked
into `tools/`:

```bash
# Static: parses every Kotlin file, validates XML, cross-checks Gradle aliases,
# verifies package/directory agreement, resolves internal imports, lints unused ones.
python3 tools/verify_sources.py

# Dynamic: compiles every pure-Kotlin layer and RUNS the suite on a real JVM
# (193 tests), using bundled JUnit / coroutines-test / serialization shims.
KOTLINC=/path/to/kotlinc tools/verify/run_core_tests.sh

# Typecheck: compiles the Android-facing layers (bluetooth, data, di, export,
# simulation, ViewModels) against a real API-35 android.jar.
ANDROID_JAR=$ANDROID_HOME/platforms/android-35/android.jar \
    KOTLINC=/path/to/kotlinc tools/verify/typecheck_android.sh
```

`run_core_tests.sh` is not a substitute for Gradle — it cannot compile Compose, Room or
Hilt. It exists so that the diagnostic logic, which is the part that can be wrong in
interesting ways, is genuinely executed rather than merely eyeballed.

Both tools are honest about their limits:

- `verify_sources.py` catches syntax errors, broken imports and Gradle alias typos — not
  type errors in the Android layers.
- `run_core_tests.sh` covers `core/`, `gatt/`, `vendor/`, `bms/`, `capability/`,
  `export/` and `simulation/` — 193 tests. It cannot compile Compose, Room, Hilt or
  anything importing `android.*`, including `PdfExporter` and `AndroidGattProbe`.
- `typecheck_android.sh` covers the rest of the non-Compose Android code against a real
  `android.jar`, using narrow stand-ins for AndroidX/Dagger. It catches wrong overrides and
  missing bindings, but it is still not a Gradle build.
- **Compose UI code is only syntax- and import-checked.** A wrong modifier or parameter name
  in `ui/` will only surface in a real build.

The Android-facing code (Compose, Room, Hilt wiring) is written against the documented
APIs, and `SessionRecorderTest` + `BluScopeDatabaseTest` exercise the persistence layer
against real SQLite via Robolectric and on-device instrumentation respectively.

---

## Model caveats, stated plainly

These are real limitations, not hedging:

- **Distance is an estimate.** Multipath and body absorption can move it by a factor of
  two indoors. The UI always shows a band, never a bare number.
- **Throughput is a ceiling.** The model assumes zero retransmissions. Real throughput is
  lower; the number exists to explain *why* a link is slow, not to promise a rate.
- **Packet loss needs time.** Below roughly eight expected frames, `PacketLossEstimator`
  returns null rather than guess.
- **Trend needs a baseline.** Under four seconds of data the slope is noise, so no fade is
  claimed.
- **Nothing has run on real hardware.** No Android SDK and no radio were available where
  this was built. See `docs/GAP_ANALYSIS.md` for the specific tests that remain.
- **JK BMS is recognised but not decoded.** The protocol is declared, the decoder is not
  written — so it reports as unsupported rather than producing numbers.
- **Classic discovery only.** BlueScope enumerates Classic profiles; it does not open
  RFCOMM or A2DP connections, which would interrupt a device the user is actively using.
