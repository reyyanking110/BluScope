
# BlueScope
### Universal Bluetooth & Hardware Diagnostics for Android

<p align="center">
  <img src="https://img.shields.io/badge/BLUESCOPE-BLUETOOTH_INTELLIGENCE-0B1728?style=for-the-badge&logo=bluetooth&logoColor=38BDF8"/>
</p>

<p align="center">
  <strong>DISCOVER. ANALYZE. UNDERSTAND.</strong>
</p>

<p align="center">
  A next-generation Android Bluetooth diagnostics platform transforming raw wireless observations into explainable technical intelligence.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/PLATFORM-ANDROID-3DDC84?style=for-the-badge&logo=android&logoColor=white"/>
  <img src="https://img.shields.io/badge/LANGUAGE-KOTLIN-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white"/>
  <img src="https://img.shields.io/badge/UI-JETPACK_COMPOSE-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white"/>
  <img src="https://img.shields.io/badge/BLUETOOTH-BLE_+_CLASSIC-0082FC?style=for-the-badge&logo=bluetooth&logoColor=white"/>
</p>

<p align="center">
  <a href="#overview">Overview</a> •
  <a href="#features">Features</a> •
  <a href="#diagnostic-engine">Diagnostics</a> •
  <a href="#architecture">Architecture</a> •
  <a href="#installation">Installation</a>
</p>

---

## 01 — Overview

**BlueScope** is a native Android Bluetooth diagnostics and hardware intelligence application designed to discover, inspect, analyze, and monitor compatible Bluetooth devices.

Unlike conventional Bluetooth scanner applications that simply display device names and signal strength, BlueScope focuses on understanding the underlying wireless link and presenting actionable diagnostic findings.

Its diagnostic engine combines signal processing, statistical analysis, radio observations, GATT inspection, battery information, and supported vendor protocols.

> No fabricated telemetry. No unexplained verdicts. No black-box diagnostics.

---

## 02 — Features

| Module | Capabilities |
|:--|:--|
| Bluetooth Discovery | BLE scanning and Bluetooth Classic discovery |
| Signal Intelligence | RSSI smoothing, stability and fade analysis |
| Range Estimation | Log-distance path-loss model with uncertainty |
| Packet Analysis | Duty-cycle-aware advertisement loss estimation |
| Throughput Analysis | Connection-event throughput ceiling |
| Interference Analysis | RSSI jitter and signal-loss correlation |
| GATT Explorer | Service, characteristic and descriptor inspection |
| Battery Diagnostics | Standard Battery Service and Battery Power State |
| Device Information | Manufacturer, model and firmware where exposed |
| Capability Analysis | Four-state capability verification |
| BMS Diagnostics | Supported Xiaoxiang/JBD and Daly frame decoders |
| Vendor Protocols | Extensible adapter architecture and Ruuvi RAWv2 decoder |
| Live Monitoring | Historical signal and telemetry observations |
| Reports | JSON, CSV and PDF exports |

---

## 03 — Diagnostic Engine

BlueScope's core differentiator is its explainable diagnostic architecture.

Instead of displaying isolated numbers, the engine analyzes collected observations and generates structured findings.

### Signal Processing

- Exponential Moving Average (EMA).
- Median-based outlier damping.
- RSSI stability analysis.
- Least-squares signal trend estimation.
- Fade detection with minimum observation windows.
- Statistical variation analysis.

### Range Estimation

BlueScope uses an inverted log-distance path-loss model.

Distance estimates are presented with uncertainty bands rather than being treated as exact physical measurements.

### Packet Loss Attribution

Passive Bluetooth scanning does not continuously listen to every advertisement.

BlueScope incorporates the scanning profile's duty cycle into packet-loss estimation.

This prevents scanner inactivity from being incorrectly attributed to wireless interference.

### Throughput Analysis

The engine estimates a theoretical connection-event throughput ceiling using connection intervals and payload constraints.

It does not confuse theoretical capacity with measured application throughput.

### Interference Analysis

Combines:

- RSSI variation.
- Signal instability.
- Advertisement shortfall.
- Strong-signal-but-lossy patterns.

Findings include supporting evidence and recommended remediation.

---

## 04 — Battery & Hardware Diagnostics

BlueScope supports standard Bluetooth battery information where devices expose the corresponding characteristics.

### Standard Bluetooth Services

| Service | UUID |
|:--|:--|
| Battery Service | `0x180F` |
| Battery Level | `0x2A19` |
| Battery Power State | `0x2A1A` |
| Device Information | `0x180A` |

### Battery Information

Depending on device support, BlueScope can inspect:

- Battery percentage.
- Battery power state.
- Charging-related information when exposed.
- Manufacturer-specific battery telemetry.
- Voltage.
- Current.
- Temperature.
- Capacity.
- State of charge.
- State of health.
- Individual cell measurements.

**Important:** The standard Bluetooth Battery Service exposes battery percentage, not universal voltage, current, capacity, or battery health measurements. Additional metrics require compatible device-specific characteristics or protocols.

### Compatible Device Categories

- Wireless earbuds and headphones.
- Bluetooth speakers.
- Smartwatches and fitness bands.
- Android smartphones.
- Bluetooth keyboards and mice.
- Smart power banks.
- Compatible battery management systems.
- Supported electric vehicle battery interfaces.

Device capabilities depend on the Bluetooth services, manufacturer protocols, permissions, and firmware exposed by each device.

---

## 05 — Data Integrity & Provenance

BlueScope is designed around technical transparency.

Every diagnostic value carries provenance information.

| Classification | Meaning |
|:--|:--|
| `MEASURED` | Directly measured observation |
| `ADVERTISED` | Information received through Bluetooth advertising |
| `ESTIMATED` | Derived estimate with uncertainty |
| `INFERRED` | Conclusion derived from available evidence |

### Capability Verification

The capability analyzer uses four distinct states:

- `VERIFIED` — Capability successfully verified through actual access.
- `PRESENT_NOT_READ` — Service or characteristic is present but not successfully read.
- `ABSENT` — Enumerated device does not expose the capability.
- `UNVERIFIED` — Insufficient information to determine support.

### Missing Data Policy

BlueScope never manufactures missing hardware measurements.

Unavailable information is represented explicitly rather than replaced with assumptions or demonstration values.

---

## 06 — Vendor Protocol Architecture

BlueScope uses a modular adapter architecture for supported vendor-specific protocols.

| Adapter | Functionality |
|:--|:--|
| Ruuvi | Published RAWv2 telemetry decoding |
| Apple | Vendor identification and raw payload inspection |
| Xiaomi | Vendor identification and raw payload inspection |
| Xiaoxiang/JBD | Supported BMS frame decoding |
| Daly | Supported BMS frame decoding |

Undocumented or unverified vendor payloads are not decoded using speculative byte offsets.

Protocol support depends on compatible devices and valid frames.

---

## 07 — Architecture

BlueScope follows a modular architecture with a pure Kotlin diagnostic core.

```text
BlueScope/
│
├── app/
│
├── core/
│   ├── model/
│   └── signal/
│
├── gatt/
├── vendor/
├── bms/
├── capability/
├── export/
├── bluetooth/
├── data/
├── simulation/
├── ui/
│
└── tools/
    ├── verify_sources.py
    └── verify/
        └── run_core_tests.sh
```

### Architectural Principles

**1. Pure Diagnostic Engine**

`LinkAnalyzer.analyze(observation, dutyCycle)` is deterministic and independent of Android APIs, clocks, and external I/O.

**2. Bluetooth Abstraction**

The `BluetoothRadio` interface separates hardware communication from the diagnostic engine.

`AndroidBluetoothRadio` provides the Android Bluetooth implementation.

**3. Physics-Based Simulation**

`SimulatedRadio` models signal propagation, Gaussian measurement noise, multipath fading, and scanning duty-cycle behavior.

It allows deterministic testing of diagnostic behavior without requiring physical Bluetooth hardware.

---

## 08 — Technology Stack

| Technology | Version / Purpose |
|:--|:--|
| Kotlin | 2.0.21 |
| Jetpack Compose | Native UI |
| Material 3 | UI foundation |
| Android Bluetooth APIs | Bluetooth communication |
| Room | 2.6.1 |
| Hilt | 2.52 |
| Kotlin Coroutines | Asynchronous operations |
| Gradle Kotlin DSL | Build configuration |
| Android SDK | 35 |
| Minimum SDK | 26 |

### Build Configuration

- Android Gradle Plugin: 8.7.3
- Compose BOM: 2024.10.01
- Kotlin: 2.0.21
- Minimum Android version: Android 8.0
- JDK: 17 or newer

---

## 09 — Installation

### Requirements

- JDK 17 or newer.
- Android SDK.
- Android Studio.
- Android SDK Platform 35.
- Gradle wrapper included in the repository.

### Clone Repository

```bash
git clone https://github.com/reyyanking110/BluScope.git

cd BluScope
```

### Build Debug APK

```bash
./gradlew :app:assembleDebug
```

### Run Unit Tests

```bash
./gradlew :app:testDebugUnitTest
```

### Run Instrumentation Tests

```bash
./gradlew :app:connectedAndroidTest
```

### APK Output

```text
app/build/outputs/apk/debug/app-debug.apk
```

The debug variant installs as `dev.bluscope.diagnostics.debug`.

> **A verified debug APK is built by CI** on a standard Android toolchain and attached to
> the workflow run as `bluscope-debug-apk` (package `dev.bluscope.diagnostics.debug`,
> 18,338,031 bytes, SHA-256 `dec5787e…3dc4bd1`). See
> [docs/BUILD_NOTES.md](docs/BUILD_NOTES.md) for the build log, every defect that was fixed
> to get there, and what is still unverified — notably that the app has not yet been run
> against real Bluetooth hardware.

---

## 10 — Verification

BlueScope includes independent verification tools for environments where the complete Android toolchain is unavailable.

### Static Verification

```bash
python3 tools/verify_sources.py
```

Checks include:

- Kotlin syntax.
- XML validation.
- Gradle configuration references.
- Internal imports.
- Package and directory consistency.
- Unused imports.

### Diagnostic Core Tests

```bash
KOTLINC=/path/to/kotlinc \
bash tools/verify/run_core_tests.sh
```

### Reported Test Results

**193 JVM tests passing**

These JVM tests do not replace a complete Android Gradle build or real-device validation.

Compose, Room, Hilt, and Android-specific integration still require the Android toolchain.

---

## 11 — Engineering Philosophy

| Principle | Commitment |
|:--|:--|
| Accuracy over appearance | Diagnostic correctness must come first |
| Evidence over assumptions | Every finding explains its reasoning |
| Transparency over false precision | Estimates retain their uncertainty |
| Modularity over hardcoding | Protocols remain independently extensible |
| Real functionality over mock interfaces | Real hardware interaction wherever supported |

---

## 12 — Project Status

BlueScope has an implemented diagnostic core, Bluetooth-related Android modules, persistence architecture, Compose interface, and independent verification tooling.

The diagnostic core has been reported to pass 193 JVM tests.

The complete Android application build and physical-device compatibility still require validation in an Android development environment.

Not every Bluetooth device exposes the same hardware information or supports the same diagnostic operations.

---

## 13 — Future Development

Potential future improvements include:

- [ ] Expanded manufacturer-specific protocol support.
- [ ] Additional BMS integrations.
- [ ] Advanced telemetry visualization.
- [ ] Improved device identification.
- [ ] Expanded Bluetooth Classic profile inspection.
- [ ] Enhanced hardware compatibility testing.
- [ ] More advanced 3D device visualization.
- [ ] Additional diagnostic report capabilities.

---

## 14 — Contributing

Contributions are welcome.

When contributing:

1. Preserve the existing diagnostic architecture.
2. Add tests for new parsing and analysis functionality.
3. Document manufacturer-specific protocol assumptions.
4. Never fabricate unavailable measurements.
5. Preserve provenance and capability verification.
6. Validate Android-specific changes using the actual Android toolchain.

---

## 15 — License

Add an appropriate open-source license before distributing or accepting external contributions.

---

<p align="center">

  <img src="https://img.shields.io/badge/BUILT_WITH-KOTLIN-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white"/>

</p>

<h2 align="center">BLUESCOPE</h2>

<p align="center">
  <strong>Discover the Signal. Understand the Hardware.</strong>
  <br/>
  <sub>Engineering precision. Explainable diagnostics. Real hardware intelligence.</sub>
</p>

<p align="center">
  <a href="https://github.com/reyyanking110/BluScope">
    EXPLORE THE REPOSITORY
  </a>
</p>
