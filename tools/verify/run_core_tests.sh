#!/usr/bin/env bash
#
# Compiles and *runs* the pure-Kotlin diagnostic engine plus its unit tests using only
# a Kotlin compiler (no Gradle, no Android SDK, no network).
#
# This is the sandbox-grade equivalent of `./gradlew :app:testDebugUnitTest` for the
# core module. The Android-facing layers (Compose, Room, Hilt) are verified statically
# by tools/verify_sources.py and must be compiled with the real toolchain.
#
# Requirements:
#   KOTLINC       - path to kotlinc (default: kotlinc on PATH)
#   JAVA_HOME     - a JRE/JDK (kotlinc itself needs one)
#
# Usage: tools/verify/run_core_tests.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
KOTLINC="${KOTLINC:-kotlinc}"
OUT="${OUT:-$(mktemp -d)}"

if ! command -v "$KOTLINC" >/dev/null 2>&1 && [[ ! -x "$KOTLINC" ]]; then
    echo "kotlinc not found. Set KOTLINC=/path/to/kotlinc and retry." >&2
    exit 2
fi

# kotlinc ships its own stdlib; locate it so -no-stdlib builds stay reproducible.
KOTLINC_HOME="$(dirname "$(readlink -f "$(command -v "$KOTLINC" || echo "$KOTLINC")")")/.."
STDLIB="$KOTLINC_HOME/lib/kotlin-stdlib.jar"
if [[ ! -f "$STDLIB" ]]; then
    echo "Could not locate kotlin-stdlib.jar next to $KOTLINC" >&2
    exit 2
fi

# Coroutines are needed by the transport seam and the simulator. Gradle resolves this
# from Maven Central; the Kotlin compiler distribution happens to bundle the same JVM
# artifact, so reuse it. Override with BLUSCOPE_EXTRA_JARS if that ever changes.
COROUTINES_JAR="$KOTLINC_HOME/lib/kotlinx-coroutines-core-jvm.jar"
EXTRA_CP=""
if [[ -f "$COROUTINES_JAR" ]]; then
    EXTRA_CP=":$COROUTINES_JAR"
else
    echo "warning: $COROUTINES_JAR not found; simulator tests will not compile" >&2
fi
for jar in ${BLUSCOPE_EXTRA_JARS:-}; do
    EXTRA_CP="$EXTRA_CP:$jar"
done

# The engine plus the transport seam and the simulator. These are the layers that need
# no Android runtime, so they can be compiled and executed anywhere.
CORE_MAIN=(
    "$ROOT/app/src/main/java/dev/bluscope/diagnostics/core/model/"*.kt
    "$ROOT/app/src/main/java/dev/bluscope/diagnostics/core/signal/"*.kt
    "$ROOT/app/src/main/java/dev/bluscope/diagnostics/gatt/"*.kt
    "$ROOT/app/src/main/java/dev/bluscope/diagnostics/vendor/"*.kt
    "$ROOT/app/src/main/java/dev/bluscope/diagnostics/bms/"*.kt
    "$ROOT/app/src/main/java/dev/bluscope/diagnostics/capability/"*.kt
    "$ROOT/app/src/main/java/dev/bluscope/diagnostics/export/ReportData.kt"
    "$ROOT/app/src/main/java/dev/bluscope/diagnostics/export/JsonExporter.kt"
    "$ROOT/app/src/main/java/dev/bluscope/diagnostics/export/CsvExporter.kt"
    "$ROOT/app/src/main/java/dev/bluscope/diagnostics/bluetooth/BluetoothRadio.kt"
    "$ROOT/app/src/main/java/dev/bluscope/diagnostics/bluetooth/GattCollector.kt"
    "$ROOT/app/src/main/java/dev/bluscope/diagnostics/data/DeviceProfileAssembler.kt"
    "$ROOT/app/src/main/java/dev/bluscope/diagnostics/bluetooth/ManufacturerIds.kt"
    "$ROOT/app/src/main/java/dev/bluscope/diagnostics/simulation/SimulatedRadio.kt"
)

CORE_TESTS=(
    "$ROOT/app/src/test/java/dev/bluscope/diagnostics/core/signal/"*.kt
    "$ROOT/app/src/test/java/dev/bluscope/diagnostics/simulation/"*.kt
    "$ROOT/app/src/test/java/dev/bluscope/diagnostics/core/model/"*.kt
    "$ROOT/app/src/test/java/dev/bluscope/diagnostics/gatt/"*.kt
    "$ROOT/app/src/test/java/dev/bluscope/diagnostics/bms/"*.kt
    "$ROOT/app/src/test/java/dev/bluscope/diagnostics/vendor/"*.kt
    "$ROOT/app/src/test/java/dev/bluscope/diagnostics/capability/"*.kt
    "$ROOT/app/src/test/java/dev/bluscope/diagnostics/export/"*.kt
    "$ROOT/app/src/test/java/dev/bluscope/diagnostics/data/DeviceProfileAssemblerTest.kt"
)

SHIM=(
    "$ROOT/tools/verify/junitshim/org/junit/Assert.kt"
    "$ROOT/tools/verify/junitshim/org/junit/Test.kt"
    "$ROOT/tools/verify/junitshim/kotlinx/coroutines/test/RunTest.kt"
    "$ROOT/tools/verify/junitshim/kotlinx/serialization/json/JsonShim.kt"
    "$ROOT/tools/verify/junitshim/Runner.kt"
)

echo "==> Compiling diagnostic engine"
mkdir -p "$OUT/engine"
"$KOTLINC" -no-stdlib -nowarn -cp "$STDLIB$EXTRA_CP" -d "$OUT/engine" \
    "${CORE_MAIN[@]}" \
    "$ROOT/tools/verify/junitshim/javax/inject/Shims.kt" \
    "$ROOT/tools/verify/junitshim/kotlinx/serialization/json/JsonShim.kt"

echo "==> Compiling engine + tests + JUnit shim"
mkdir -p "$OUT/tests"
# One module: main sources are recompiled alongside the tests so `internal` declarations
# are visible, mirroring how Gradle treats a unit-test source set.
"$KOTLINC" -no-stdlib -nowarn -cp "$STDLIB$EXTRA_CP" -d "$OUT/tests" \
    "${CORE_MAIN[@]}" "${CORE_TESTS[@]}" "${SHIM[@]}" \
    "$ROOT/tools/verify/junitshim/javax/inject/Shims.kt"

TEST_CLASSES=(
    dev.bluscope.diagnostics.core.signal.RssiFilterTest
    dev.bluscope.diagnostics.core.signal.DistanceEstimatorTest
    dev.bluscope.diagnostics.core.signal.RssiTrendEstimatorTest
    dev.bluscope.diagnostics.core.signal.PacketLossEstimatorTest
    dev.bluscope.diagnostics.core.signal.ThroughputModelTest
    dev.bluscope.diagnostics.core.signal.InterferenceAnalyzerTest
    dev.bluscope.diagnostics.core.signal.LinkAnalyzerTest
    dev.bluscope.diagnostics.simulation.SimulatedRadioTest
    dev.bluscope.diagnostics.core.model.ReportFormatterTest
    dev.bluscope.diagnostics.gatt.BatteryParserTest
    dev.bluscope.diagnostics.gatt.DeviceInformationParserTest
    dev.bluscope.diagnostics.bms.BmsDecoderTest
    dev.bluscope.diagnostics.vendor.VendorAdapterTest
    dev.bluscope.diagnostics.capability.CapabilityAnalyzerTest
    dev.bluscope.diagnostics.export.JsonExporterTest
    dev.bluscope.diagnostics.export.CsvExporterTest
    dev.bluscope.diagnostics.export.ReportDataMapperTest
    dev.bluscope.diagnostics.data.DeviceProfileAssemblerTest
)

RUNTIME_CP="$STDLIB$EXTRA_CP:$OUT/tests"
echo "==> Running tests"
java -cp "$RUNTIME_CP" Runner "${TEST_CLASSES[@]}"
