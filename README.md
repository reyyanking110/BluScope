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
| GATT probing | Real `connectGatt`, MTU negotiation, service discovery, read-loop throughput |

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

## Architecture

```
core/model        Pure data. No Android imports.
core/signal       The engine: filters, estimators, analyzer. Pure Kotlin, deterministic.
bluetooth/        BluetoothRadio seam + real Android implementation.
data/             Session lifecycle, batched persistence, settings.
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
./gradlew :app:assembleDebug      # build
./gradlew :app:testDebugUnitTest  # JVM unit tests
./gradlew :app:connectedAndroidTest  # on-device tests
```

Stack: Kotlin 2.0.21 · Compose (BOM 2024.10.01) · Hilt 2.52 · Room 2.6.1 ·
AGP 8.7.3 · minSdk 26 / targetSdk 35.

---

## Verification without Android

The Android toolchain is not always available. Two tools close that gap, both checked
into `tools/`:

```bash
# Static: parses every Kotlin file, validates XML, cross-checks Gradle aliases,
# verifies package/directory agreement, and resolves internal imports across files.
python3 tools/verify_sources.py

# Dynamic: compiles the engine + simulator and RUNS the test suite on a real JVM,
# using a bundled JUnit shim (no Maven Central required).
KOTLINC=/path/to/kotlinc tools/verify/run_core_tests.sh
```

`run_core_tests.sh` is not a substitute for Gradle — it cannot compile Compose, Room or
Hilt. It exists so that the diagnostic logic, which is the part that can be wrong in
interesting ways, is genuinely executed rather than merely eyeballed.

Both tools are honest about their limits:

- `verify_sources.py` catches syntax errors, broken imports and Gradle alias typos — not
  type errors in the Android layers.
- `run_core_tests.sh` covers `core/` and `simulation/` only.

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
