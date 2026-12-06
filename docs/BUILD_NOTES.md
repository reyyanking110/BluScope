# Building BlueScope

## Status of this environment

`./gradlew :app:assembleDebug` **cannot produce an APK here, and no APK was produced.**
This is an environment limitation, not a project defect. The exact failure is at the very
first step:

```
$ ./gradlew :app:assembleDebug --no-daemon
Downloading https://services.gradle.org/distributions/gradle-8.9-bin.zip
Exception in thread "main" javax.net.ssl.SSLHandshakeException: Remote host terminated the handshake
        at org.gradle.wrapper.Install.forceFetch(SourceFile:2)
Caused by: java.io.EOFException: SSL peer shut down incorrectly
```

### What is missing

| Requirement | State |
|---|---|
| JDK 17+ | Not installed system-wide (a JRE was borrowed from PyPI `jdk4py` purely to run kotlinc) |
| Gradle 8.9 distribution | **Missing.** `services.gradle.org` is firewalled → wrapper cannot bootstrap |
| Android SDK (platform 35, build-tools) | **Missing.** The SDK manager downloads from `dl.google.com`, which is firewalled |
| Maven Central / Google Maven artifacts | **Unreachable.** AGP, Compose, Room, Hilt, kotlinx-serialization etc. cannot be resolved |
| Network to the above | TCP connects, but every TLS handshake is reset (`SSL_ERROR_SYSCALL`) |

Verified with both `curl` and the JVM's own TLS stack, on IPv4 and IPv6, with no proxy
configured. Only `pypi.org`, `files.pythonhosted.org`, `registry.npmjs.org` and
`github.com`/`api.github.com` are reachable, which is why this project's verification
tooling is built on PyPI + npm packages rather than on Gradle.

So: **no `app/build/outputs/apk/debug/app-debug.apk` exists.** Any claim otherwise would be
false. What *was* done instead:

1. The whole Android-facing layer was **typechecked with kotlinc against a real API-35
   `android.jar`** (fetched from GitHub, since Google Maven is blocked). That found five
   genuine compile errors and two Dagger wiring errors, all fixed — see below.
2. Everything that can be compiled and executed offline is compiled and executed:
   **193/193 unit tests pass** (`tools/verify/run_core_tests.sh`).
3. The project was tidied so that an Android Studio build should succeed on the first try.

## Expected APK path after a real build

```
app/build/outputs/apk/debug/app-debug.apk
```

The debug variant carries `applicationIdSuffix = ".debug"`, so the installed package is
`dev.bluscope.diagnostics.debug`, and its FileProvider authority is
`dev.bluscope.diagnostics.debug.exports` (the manifest uses `${applicationId}`, so the
suffix is applied correctly for both variants).

## Building it yourself

Requirements: Android Studio Ladybug (2024.2.1) or newer, or a CLI with JDK 17+ and the
Android SDK for API 35 (build-tools 35.0.0).

```bash
# 1. Point Gradle at your SDK (never commit this file)
echo "sdk.dir=$HOME/Android/Sdk" > local.properties

# 2. Build
./gradlew :app:assembleDebug

# 3. Install
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

First sync downloads about 1.5 GB of dependencies; allow 10–20 minutes on a cold cache.

### If the sync fails

- **`Unsupported class file major version`** — your JDK is too new for AGP 8.7.3. Use JDK 17
  or 21 (Android Studio's bundled JBR 21 is fine).
- **`SDK location not found`** — `local.properties` is missing or `sdk.dir` is wrong.
- **`Failed to find Platform SDK with path: platforms;android-35`** — install "Android SDK
  Platform 35" in SDK Manager, then sync again.
- **KSP/Hilt errors mentioning `UnsupportedMetadataVersion`** — the Kotlin (2.0.21), KSP
  (2.0.21-1.0.28) and Hilt (2.52) versions are pinned in `gradle/libs.versions.toml` and must
  move together; do not bump one alone.

## Defects found and fixed while preparing this build

All of these were real compile or runtime-wiring errors that would have failed the build or
crashed the app. They survived `verify_sources.py` because that tool parses but does not
typecheck; `tools/verify/typecheck_android.sh` now catches this class of problem.

**Compile errors**

1. `PdfExporter.kt` declared **two companion objects** — Kotlin allows one per class. The
   layout constants were split into a nested `object Layout`; the file now typechecks against
   the real `android.graphics.pdf` API.
2. `AndroidBluetoothRadio.kt` and `AndroidGattProbe.kt` both overrode
   `BluetoothGattCallback.onConnectionUpdated`. **That method does not exist in the public
   SDK** — it is absent from `android.jar` for API 35 and appears in no public docs. Both
   overrides were dead code; the negotiated connection interval is simply not exposed by the
   platform. It is now reported as `null` (throughput figures that depend on it report as
   unavailable) instead of being invented.
3. `ClassicDiscovery.kt` assigned `Array<out Parcelable>?` to `Array<ParcelUuid>?`.
   `getParcelableArrayExtra` is not generic on the platform, so the result is now narrowed
   with `filterIsInstance<ParcelUuid>()`.
4. `ScanViewModel` called `coordinator.observePeers(...)`. **`ScanCoordinator` has no such
   function** — `observePeers` lives on `SessionRecorder`. The coordinator is a dependency of
   that ViewModel, but not the one that owns peer storage; `SessionRecorder` is now injected
   and used.
5. `SettingsScreen.kt`'s `SettingsViewModel` declared `radio: BluetoothRadio` as a plain
   constructor parameter and then used `radio` inside a property initializer, which Kotlin
   does not permit for non-`val` parameters. It is now `private val`.

**Dagger / Hilt wiring errors** (these fail at `:app:kspDebugKotlin`, not at Kotlin compile)

6. `AndroidBluetoothRadio`, `AndroidGattProbe` and `ClassicDiscovery` injected a bare
   `Context`. Hilt only provides `@ApplicationContext` and `@ActivityContext`; an unqualified
   `Context` has no binding, so the graph would not build. All three now use
   `@ApplicationContext`.
7. `ScanViewModel` was missing the `SessionRecorder` binding implied by fix 4 (same root
   cause).

**Privacy defect (not a build error)**

8. The manifest set `android:allowBackup="true"` with the default file-domain backup, so
   every exported report in `files/exports/` — which contains device addresses, serial
   numbers and firmware versions — was eligible for **cloud backup**, contradicting an
   explicit comment in `ExportService` saying reports stay app-private. Both
   `backup_rules.xml` and `data_extraction_rules.xml` now exclude `exports/`.

## Verification you can reproduce offline

```bash
# Pure-Kotlin engine + 193 unit tests (needs only a JDK and kotlinc)
KOTLINC=/path/to/kotlinc tools/verify/run_core_tests.sh

# Syntax, XML, Gradle/TOML alias and import-hygiene checks
python3 tools/verify_sources.py

# Typecheck the Android layer against a real android.jar
ANDROID_JAR=$ANDROID_HOME/platforms/android-35/android.jar \
    KOTLINC=/path/to/kotlinc tools/verify/typecheck_android.sh
```

`typecheck_android.sh` uses signature-faithful stand-ins for the AndroidX/Dagger artifacts
that cannot be downloaded here (`tools/verify/apistubs/`). Those stubs are deliberately
narrow — a permissive stub hides bugs — but they are still stubs: **`assembleDebug` remains
the only authoritative check**, and it has not been run successfully anywhere.

## What is genuinely unverified

- **Compose UI code** (`ui/screens/*Screen.kt`, `ui/components/*.kt`, `ui/theme/*.kt`) has
  only been syntax- and import-checked. Compose is not stubbed, so a wrong modifier or
  parameter name there would surface as a compile error in a real build. This is the largest
  remaining unknown.
- **Room schema generation** — KSP emits the schema; `app/schemas/` does not exist yet
  because no build has completed. It will be created on first successful build.
- **Hilt graph correctness beyond bindings** — the stubs verify that the *qualifiers* are
  right, not that every edge of the graph resolves.
- Released-build minification (`isMinifyEnabled = true` + R8) has never been exercised; the
  `proguard-rules.pro` keeps model and Room classes but nothing has been verified against R8.
