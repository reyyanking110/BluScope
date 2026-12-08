# BlueScope — Gap Analysis and Completion Matrix

**Analysis date:** 2026-12-04
**Branch:** `arena/190c1b54-bluscope`
**Baseline commit at start of work:** `ae8c6d8`

## Important scope note

**No "Universal Bluetooth Diagnostics specification" document exists in this repository.**
`README.md` is the only documentation committed at baseline, and it contains no
requirements list. This analysis therefore treats the following as the requirement set:

1. The twelve feature areas enumerated in the task brief.
2. Behaviour already documented in `README.md`, treated as implicit requirements.

If a formal specification exists elsewhere, this matrix must be re-run against it. Nothing
below assumes requirements that were never stated.

---

## Part 1 — Inventory of the baseline (all 45 source files inspected)

### Fully implemented

| Area | Evidence | Notes |
|---|---|---|
| RSSI smoothing | `RssiFilter`, 12 tests | EMA + median + outlier damping |
| Fade/trend detection | `RssiTrendEstimator`, 7 tests | Least-squares dB/min, min-span guard |
| Distance estimation | `DistanceEstimator`, 10 tests | Inverted path loss + σ band |
| Packet-loss estimation | `PacketLossEstimator`, 8 tests | Duty-cycle attribution |
| Throughput modelling | `ThroughputModel`, 10 tests | Connection-event ceiling |
| Interference analysis | `InterferenceAnalyzer`, 5 tests | Jitter + strong-but-lossy signature |
| Diagnosis composition | `LinkAnalyzer`, 17 tests | Metrics + explainable findings |
| Text report | `ReportFormatter`, 8 tests | Plain-text share |
| LE scanning | `AndroidBluetoothRadio.scan()` | Real `BluetoothLeScanner` |
| Room persistence | `BluScopeDatabase`, `BluScopeDao`, `SessionRecorder` | Batched writes, cascade delete |
| Simulation | `SimulatedRadio`, 7 tests | Path-loss model with fading |
| Compose UI | 5 screens/components | Scan list, detail, settings |
| Verification tooling | `verify_sources.py`, `run_core_tests.sh` | 87 tests at baseline |

### Partially implemented

| Area | What existed | What was missing |
|---|---|---|
| GATT connection | `connect()` emitted service summaries, MTU, interval | **Never read a single characteristic.** No battery, no DIS, no telemetry |
| Throughput measurement | Read loop over the first readable characteristic | Only measured; never surfaced in the UI; no GATT status handling |
| Transport model | `Transport` enum had `CLASSIC` and `DUAL` | Nothing ever produced them — dead enum values |
| Peer detail | Rendered link metrics and findings | No device, battery, capability or export surface |

### Missing entirely

- Bluetooth Classic discovery and SDP
- Battery Service (0x180F / 0x2A19) parsing
- Device Information Service (0x180A) parsing
- Battery voltage / current / temperature / capacity
- Vendor telemetry adapters
- Earbud / charging-case battery
- BMS and power-bank diagnostics
- Capability analyzer
- JSON, CSV, PDF exports

### UI placeholders only (claimed nothing, did nothing)

- `DiagnosticReport.toReport()` — constructed but never rendered or exported
- `ScanProgress` — defined, only used for its duty-cycle field
- `GattUuids` — a small name map, no decoding

### Never tested on real hardware

**Every Android-facing class.** No physical Bluetooth device was available in the
environment where this was built (no Android SDK, no radio). See Part 4.

---

## Part 2 — What was implemented in this pass

All of the following are new, compile, and are covered by passing JVM tests.

| Module | Contents |
|---|---|
| `gatt/` | `ByteReader` (bounds-checked LE + IEEE-11073 SFLOAT), `BatteryParser`, `DeviceInformationParser`, `GattUuids` |
| `vendor/` | `VendorAdapter` contract, `AppleAdapter`, `XiaomiAdapter`, `RuuviAdapter` |
| `bms/` | `BmsProtocol`, `XiaoxiangDecoder`, `DalyDecoder`, `BmsDetector`, `BmsReading` |
| `capability/` | `CapabilityAnalyzer` with four-state verification model |
| `export/` | `ReportData` + mapper, `JsonExporter`, `CsvExporter`, `PdfExporter`, `ExportService` |
| `bluetooth/` | `ClassicDiscovery` (BR/EDR + SDP), `AndroidGattProbe` (real characteristic reads) |
| `data/` | `DeviceProfileAssembler` (raw bytes → profile + capabilities) |
| `ui/` | `TelemetryComponents`, extended `PeerDetailScreen`, export row |

### Two real bugs found by the tests during this work

1. **BMS checksum byte order.** Both decoders read the checksum as little-endian via
   `ByteReader.u16()` but the frame format transmits it big-endian. Every valid frame was
   rejected. Fixed by reading the two bytes in wire order.
2. **Ruuvi pressure scaling.** RAWv2 pressure is `raw * 50000 + 50000` Pa; the code did
   `raw + 50000`, under-reporting by a factor of ~50000. Fixed; the test now uses a
   physically realistic raw value.

Both were caught because the tests construct frames from the documented layout and assert
on decoded values — not because the code looked wrong.

---

## Part 3 — Requirement-by-requirement completion matrix

Legend for **Status**:
- ✅ **Implemented and verified** — code exists, unit-tested, test passes.
- 🟡 **Implemented, unverified on hardware** — code exists and is unit-tested, but has
  never run against a physical device.
- 🔵 **Partial by design** — implemented to the extent the protocol allows; the remainder
  is explicitly refused rather than guessed.
- ⬜ **Not implemented** — stated plainly.

No row is marked ✅ unless a test names and exercises the behaviour.

| # | Requirement | Status | Implementation | Verification |
|---|---|---|---|---|
| 1 | Bluetooth Classic discovery | 🟡 | `ClassicDiscovery.discover()` — `ACTION_FOUND`/`ACTION_UUID`, duty-cycled 12 s window | Static only; no device |
| 2 | Classic supported connections | 🔵 | `ClassicDiscovery.bondedDevices()` enumerates; **profile connections (RFCOMM/A2DP) deliberately not opened** to avoid hijacking live audio | Static only |
| 3 | Classic profile enumeration (SDP) | 🟡 | `ClassicProfiles` maps 20 assigned UUIDs; `ClassicDevice.profileNames` | Static only |
| 4 | Battery Service detection | ✅ | `CapabilityAnalyzer` via `GattUuids.isBatteryService` | `CapabilityAnalyzerTest` (15 tests in class) |
| 5 | Battery Level parsing (0x2A19) | ✅ | `BatteryParser.parseLevel` | `BatteryParserTest` (14 tests in class) |
| 6 | Battery level range validation | ✅ | Rejects >100 rather than clamping | `out of range value is rejected not clamped` |
| 7 | Battery Power State (0x2A1A) | ✅ | `BatteryParser.parsePowerState` | `BatteryParserTest` (14 tests in class) |
| 8 | Device Information Service | ✅ | `DeviceInformationParser.parse` | `DeviceInformationParserTest` (11 tests) |
| 9 | DIS binary layouts (System ID, PnP ID) | ✅ | `decodeSystemId`, `decodePnpId` | `DeviceInformationParserTest` (11 tests) |
| 10 | Battery voltage | 🔵 | Reported **only** if a vendor characteristic carries it (Ruuvi RAWv2). Never derived from % | `VendorAdapterTest` (12 tests) |
| 11 | Battery current | 🔵 | Same. Parsed for BMS packs; not invented for peripherals | `BmsDecoderTest` (20 tests in class) |
| 12 | Battery temperature | 🔵 | Ruuvi RAWv2 measured; BMS temperatures decoded | `VendorAdapterTest`, `BmsDecoderTest` |
| 13 | Battery capacity (mAh/Ah) | 🔵 | BMS nominal capacity decoded; peripherals: not in SIG spec, so null | `BatteryParserTest`, `BmsDecoderTest` |
| 14 | Runtime estimate | ✅ | `BatteryInfo.runtimeEstimateHours` — refuses null/zero/negative inputs | `BatteryParserTest` (14 tests in class) |
| 15 | Vendor adapter framework | ✅ | `VendorAdapter` with `Confidence` enum; default `decodeCase` returns null | `VendorAdapterTest` (12 tests) |
| 16 | Apple adapter | 🔵 | Identifies vendor, surfaces raw payload, **refuses to decode battery** — payloads undocumented | `apple never reports a case battery level` |
| 17 | Xiaomi/Huami adapter | 🔵 | Same position, same refusal | `xiaomi never reports a case battery level` |
| 18 | Ruuvi adapter (published format) | ✅ | Full RAWv2 decode, length-validated | `VendorAdapterTest` (12 tests in class) |
| 19 | Earbud/charging-case battery | 🔵 | Only when an adapter decodes it; `CaseInfo` otherwise absent with an explanation | `CapabilityAnalyzerTest.no vendor adapter means no case capability` |
| 20 | BMS protocol identification | ✅ | `BmsDetector` — frame > name > UUID, refuses to assert without evidence | `BmsDecoderTest` (20 tests in class) |
| 21 | Xiaoxiang/JBD decoding | ✅ | `XiaoxiangDecoder` — full structural validation | `BmsDecoderTest` (20 tests in class) |
| 22 | Daly decoding | ✅ | `DalyDecoder` — checksum, range, explicit no-cell-table note | `BmsDecoderTest` (20 tests in class) |
| 23 | JK BMS decoding | ⬜ | `BmsProtocol.JK_BMS` declared but **no decoder**. Reported as unsupported | — |
| 24 | Power-bank diagnostics | 🔵 | Recognised only via BMS name match; no dedicated power-bank protocol implemented | — |
| 25 | Renogy / Victron | 🔵 | Recognised, documented as requiring vendor app | `detector falls back to name evidence` |
| 26 | Capability analyzer | ✅ | `CapabilityAnalyzer`, four-state model | `CapabilityAnalyzerTest` (15 tests) |
| 27 | Capability = present vs. verified distinction | ✅ | `SUPPORTED_AND_READ` ≠ `PRESENT_NOT_READ` | `advertised but unconnected battery is present-not-read` |
| 28 | JSON export | ✅ | `JsonExporter`, schema v1, null for absent | `JsonExporterTest` (7 tests) |
| 29 | CSV export | ✅ | `CsvExporter`, RFC 4180, long format, 6 columns | `CsvExporterTest` (10 tests) |
| 30 | PDF export | 🟡 | `PdfExporter` on platform `PdfDocument`, hand-paginated | **Not tested** — needs Android |
| 31 | Export file delivery | 🟡 | `ExportService` + FileProvider + share intent | Static only |
| 32 | Real GATT characteristic reads | 🟡 | `AndroidGattProbe` — both API-33+ and legacy callback paths | Static only |
| 33 | GATT read failure reporting | 🟡 | `GattSession.failedReads` with status labels | Static only |
| 34 | Provenance labelling | ✅ | `Provenance` on every `TelemetryValue` | `ReportDataMapperTest` |
| 35 | Anti-fabrication in exports | ✅ | Caveats in all three formats | `standard caveats are always present` |
| 36 | Existing architecture preserved | ✅ | No existing module rewritten; new code sits behind the existing `BluetoothRadio` seam | 193 tests green |
| 37 | All previous tests still pass | ✅ | 87 baseline tests unchanged and passing | `Tests run: 193, passed: 193` |

**Totals (37 requirements):** ✅ 20 · 🔵 10 · 🟡 6 · ⬜ 1

---

## Part 4 — Remaining real-device testing requirements

Nothing Android-facing in this project has ever run on hardware. These are the specific
things that must be checked, in priority order. Each is a *test*, not a formality.

### P0 — Blocks a credible release

1. **GATT read on a real peripheral.** `AndroidGattProbe` must return a Battery Level from
   a fitness band or BLE thermometer. Verify both the API-33+ callback and the legacy
   `onCharacteristicRead(gatt, characteristic, status)` path on an older device.
2. **Battery level >100 rejection** against a device known to send a non-conforming value,
   if one can be found. Otherwise verify the reject path with a mocked GATT.
3. **Device Information Service** on a device that exposes all six strings plus System ID
   and PnP ID. Confirm string trimming and binary layouts render correctly.
4. **Classic discovery** against a paired headset: confirm `ACTION_FOUND` arrives, SDP
   UUIDs populate `ClassicDevice.uuids`, and `sdpComplete` flips to true. Confirm discovery
   is actually cancelled on scope exit (Wi-Fi degradation test).
5. **PDF rendering.** `PdfDocument` pagination has never executed. Check: multi-page flow,
   text wrapping for long device names, and that no text is clipped at the right margin.

### P1 — Feature correctness

6. **Xiaoxiang/JBD decoder** against a real JBD-SP04 pack. The offsets were derived from
   documented layout, not a capture. Cell count, current sign and capacity scaling must all
   be cross-checked against the vendor app reading the same pack.
7. **Daly decoder** against a real Daly BMS. Specifically the `current` 30000 offset and
   the temperature −40 offset.
8. **Ruuvi RAWv2** against a physical RuuviTag. Confirm pressure and voltage against a
   reference reading.
9. **Capability states** on a device known to omit the Battery Service, confirming the app
   says "Not supported" rather than "Unverified" after a successful connection.

### P2 — Robustness

10. **GATT error 133** on a flaky link: confirm the failure is reported with the right
    message and does not leave a dangling connection.
11. **Connection timeout** path in `AndroidGattProbe` (10 s service-discovery timeout).
12. **FileProvider sharing** on API 26 and API 35: confirm the share sheet opens and the
    receiving app can read the content URI.
13. **Permission flows**: API 30 (location) vs API 31+ (`BLUETOOTH_SCAN`/`CONNECT`),
    including the denied case.
14. **Battery impact**: 10-minute balanced scan, measure drain.

### Explicitly not claimed

- **JK BMS** decoding — protocol declared, no decoder.
- **Power-bank** specific protocols — only BMS name matching.
- **Apple / Xiaomi case battery** — deliberately refused as undocumented.
- **Classic profile connections** — discovery only, by design.
- **Multi-device concurrent GATT** — not attempted.

---

## Verification commands

```bash
python3 tools/verify_sources.py                  # static: 78 files, all checks pass
KOTLINC=... tools/verify/run_core_tests.sh       # dynamic: 193 tests, 0 failures
```

The static checker covers syntax, XML, Gradle aliases, package paths, cross-file imports
and unused imports. The dynamic runner compiles and executes every pure-Kotlin layer. It
**cannot** compile Compose, Room, Hilt, or anything importing `android.*` — those files are
syntax-checked only.
