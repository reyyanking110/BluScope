#!/usr/bin/env bash
#
# Typechecks the *Android-facing* Kotlin sources (bluetooth/, data/, di/, export/,
# simulation/, ui/screens/*ViewModel.kt) with kotlinc against a real `android.jar`.
#
# Why this exists
# ---------------
# `tools/verify/run_core_tests.sh` covers the pure-Kotlin engine. Everything that touches
# `android.*` was previously only checked by `verify_sources.py`, which parses but does not
# typecheck — and parsing cannot catch an `override` of a method that does not exist, a
# wrong Dagger qualifier, or a call to a function on the wrong collaborator. Several real
# defects (see docs/BUILD_NOTES.md) survived that check and only surfaced here.
#
# The AndroidX / Dagger artifacts are not reachable from this environment (Google Maven and
# Maven Central are firewalled), so `apistubs/` contains minimal, signature-faithful
# stand-ins. They are deliberately *narrow*: a stub that is more permissive than the real
# library hides bugs, so keep each stub to the documented public shape.
#
# Requirements
#   KOTLINC        path to kotlinc
#   ANDROID_JAR    path to a platform android.jar (API 35 expected)
#   JAVA_HOME      a JDK for kotlinc itself
#
# Usage: tools/verify/typecheck_android.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
KOTLINC="${KOTLINC:-kotlinc}"
ANDROID_JAR="${ANDROID_JAR:-}"
OUT="${OUT:-$(mktemp -d)}"

if [[ -z "$ANDROID_JAR" || ! -f "$ANDROID_JAR" ]]; then
    echo "ANDROID_JAR must point at a platform android.jar (e.g. \$ANDROID_HOME/platforms/android-35/android.jar)." >&2
    exit 2
fi

KOTLINC_HOME="$(dirname "$(readlink -f "$(command -v "$KOTLINC" || echo "$KOTLINC")")")/.."
STDLIB="$KOTLINC_HOME/lib/kotlin-stdlib.jar"
COROUTINES="$KOTLINC_HOME/lib/kotlinx-coroutines-core-jvm.jar"
for jar in "$STDLIB" "$COROUTINES"; do
    if [[ ! -f "$jar" ]]; then
        echo "Could not locate $jar next to $KOTLINC" >&2
        exit 2
    fi
done

SRC="$ROOT/app/src/main/java/dev/bluscope/diagnostics"
STUBS="$ROOT/tools/verify/apistubs"
CP="$STDLIB:$COROUTINES:$ANDROID_JAR"

echo "==> Typechecking Android layer"
# shellcheck disable=SC2086
"$KOTLINC" -no-stdlib -nowarn -cp "$CP" -d "$OUT" \
    "$STUBS"/*.kt \
    "$ROOT/tools/verify/junitshim/kotlinx/serialization/json/JsonShim.kt" \
    "$SRC"/core/model/*.kt \
    "$SRC"/core/signal/*.kt \
    "$SRC"/gatt/*.kt \
    "$SRC"/vendor/*.kt \
    "$SRC"/bms/*.kt \
    "$SRC"/capability/*.kt \
    "$SRC"/export/*.kt \
    "$SRC"/bluetooth/*.kt \
    "$SRC"/simulation/*.kt \
    "$SRC"/data/db/*.kt \
    "$SRC"/data/*.kt \
    "$SRC"/di/*.kt \
    "$SRC"/ui/screens/ScanViewModel.kt \
    "$SRC"/ui/screens/PeerDetailViewModel.kt \
    2>&1 | tee "$OUT/compile.log"

# kotlinc exits 0 even on compilation errors; the log is the source of truth.
if grep -q "error:" "$OUT/compile.log"; then
    echo
    echo "FAILED: see errors above." >&2
    exit 1
fi

echo
echo "OK: Android layer typechecks ($(find "$OUT" -name '*.class' | wc -l) classes)"
echo
echo "NOTE: Compose is not stubbed here, so ui/screens/*Screen.kt and ui/components/*.kt"
echo "      are covered only by verify_sources.py (syntax/imports), not by typechecking."
