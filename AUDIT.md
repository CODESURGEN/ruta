# Ruta Audit Report (Phase 1 & Phase 2)

**Repository:** `umeshjha1998/ruta` (fork of `CODESURGEN/ruta`)  
**Toolchain:** `kotlinc-jvm 2.1.20` (JRE `21.0.13`), `kotlinx-coroutines-core-jvm:1.9.0`, Android SDK `platforms;android-36`, `build-tools;36.0.0`.

---

## Phase 1: Baseline

### 1. `bash build.sh --compile-only`
- **Status:** **FAILED** at `kotlinc`
- **Error:**
  ```
  MapsNavigation.kt:202:50: error: returns are prohibited for functions with an expression body. Use block body '{...}'.
          PHRASE_DISTANCE.find(normalise(value) ?: return null)?.groupValues?.get(1)?.let(::distanceMeters)
                                                   ^^^^^^
  build.sh: FAILED during: kotlinc
  ```

### 2. `bash test.sh`
- **Files left out by `test.sh` (non-pure / `android.*` references):**
  `Alerts.kt`, `AndroidGattTransport.kt`, `Charts.kt`, `Components.kt`, `Demo.kt`, `DiagLog.kt`, `HeroVidaAdapter.kt`, `HomeScreen.kt`, `Host.kt`, `Icons.kt`, `InsightsScreen.kt`, `InstrumentCluster.kt`, `MainActivity.kt`, `MoreScreen.kt`, `Motion.kt`, `NavigateScreen.kt`, `NavigationBridge.kt`, `Onboarding.kt`, `Pairing.kt`, `Parking.kt`, `PhoneBridge.kt`, `Platform.kt`, `RideService.kt`, `RideTracker.kt`, `RidesScreen.kt`, `ScooterConnection.kt`, `SecureStore.kt`, `Theme.kt`, `UiKit.kt`.
- **Pure files excluded with WARNING due to Kotlin 2.1.20 compile error in `MapsNavigation.kt:202`:**
  - `MapsNavigation.kt` (`returns are prohibited for functions with an expression body`)
  - `DemoData.kt` (depends on `MapsCue`, `MapsNavigationParser`)
  - `NavCountdown.kt` (depends on `MapsCue`)
- **Test results observed (`15` passed, `5` failed to compile due to excluded files):**
  - **Passed (`15`):** `BrandRegistryTest`, `CapabilitiesTest`, `IcbtProtocolTest`, `InvariantTest`, `IqubeAdapterTest`, `IqubeCodecTest`, `MessageAlertTest`, `PairingTest`, `ParkingTest`, `RangeCheckTest`, `RangeTest`, `RideAnalyticsTest`, `SimEndToEndTest`, `SimulatedGattTest`, `TelemetrySchemaTest`.
  - **Failed to compile (`5`, due to excluded `MapsNavigation.kt` / `DemoData.kt` / `NavCountdown.kt`):** `AnalyticsTest`, `CapsUiTest`, `DemoDataTest`, `ManeuverTest`, `NavTest`.
- **`python3 tests/check_icons.py`:** Passed (`245` icon references, all in `res/drawable` across `110` names).

---

## Phase 2: Audit Findings (No Code Changes Made)

Checked across all 7 areas: (1) BLE lifecycle, (2) Services & process death, (3) Concurrency, (4) Data, (5) Parsing, (6) Error handling, (7) Performance.

---

### Finding 1 — `MapsNavigation.kt:202` (P0)
- **File:Line:** `MapsNavigation.kt:202`
- **Trigger:** Compiling the app or host tests with Kotlin 2.1.x (`kotlinc-jvm 2.1.20`, K2 compiler): `phraseDistance` uses `return null` inside an expression body (`= ...`).
- **User-visible effect:** `bash build.sh --compile-only` fails to compile the app; `bash test.sh` excludes `MapsNavigation.kt`, `DemoData.kt`, and `NavCountdown.kt`, breaking compilation of `AnalyticsTest`, `CapsUiTest`, and `DemoDataTest`.
- **Severity:** **P0** (build and test blocker)
- **Evidence:** **REPRODUCED**
- **Proposed fix:** Convert `phraseDistance(value: String): Int?` to a block body `{ ... }` or use `normalise(value)?.let { PHRASE_DISTANCE.find(it)?.groupValues?.get(1)?.let(::distanceMeters) }`.
- **Regression risk:** None; identical runtime behaviour.

---

### Finding 2 — `RideService.kt:94` (P0)
- **File:Line:** `RideService.kt:94`
- **Trigger:** `RideService.goForeground()` calls `startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)` without checking `BLUETOOTH_CONNECT` or catching `SecurityException` / `ForegroundServiceStartNotAllowedException`. If `BLUETOOTH_CONNECT` is revoked before or during service start/refresh on Android 14+ (`targetSdk = 36`), `startForeground` throws `SecurityException`.
- **User-visible effect:** Uncaught exception crashes the app process.
- **Severity:** **P0** (crash)
- **Evidence:** **PROVEN FROM CODE**
- **Proposed fix:** Guard `startForeground(..., device)` in `try/catch (e: Exception)` (and check `BLUETOOTH_CONNECT` on API 31+); on failure, log via `RideLive.say(...)` and call `stopSelf()` cleanly.
- **Regression risk:** Low; normal path when `BLUETOOTH_CONNECT` is granted is unchanged.

---

### Finding 3 — `MainActivity.kt:362` (P1)
- **File:Line:** `MainActivity.kt:361-363`
- **Trigger:** `MainActivity.onStart()` registers `bluetoothReceiver` for `BluetoothAdapter.ACTION_STATE_CHANGED` with `Context.RECEIVER_NOT_EXPORTED` on API 33+. `ACTION_STATE_CHANGED` is broadcast by the system Bluetooth service (`com.android.bluetooth`, a different UID). (Contrast with `ScooterConnection.kt:241`, which correctly uses `Context.RECEIVER_EXPORTED`.)
- **User-visible effect:** On Android 13+, toggling Bluetooth on or off while Ruta is open never delivers `ACTION_STATE_CHANGED` to `bluetoothReceiver`: `autoConnect("Bluetooth turned on")` never fires and the Bluetooth-off UI state does not update until the user leaves and returns to the activity.
- **Severity:** **P1** (broken feature: auto-connect on Bluetooth toggle & live Bluetooth state refresh)
- **Evidence:** **PROVEN FROM CODE**
- **Proposed fix:** Change `Context.RECEIVER_NOT_EXPORTED` to `Context.RECEIVER_EXPORTED` at `MainActivity.kt:362`.
- **Regression risk:** Low; `ACTION_STATE_CHANGED` is a protected system broadcast and the receiver only refreshes scooters and triggers `autoConnect`.

---

### Finding 4 — `NavigationBridge.kt:198-200` & `MainActivity.kt:322, 386, 459` (P2)
- **File:Line:** `NavigationBridge.kt:198-200`, `MainActivity.kt:322, 386, 459`
- **Trigger:** `MainActivity` registers `navListener` in `onCreate` (`MainActivity.kt:322`) and only removes it in `onDestroy` (`MainActivity.kt:459`), not in `onStop`. While Google Maps has an active navigation notification (`cue != null`) and `forwarding` is enabled, `NavBridge.updateLocation()` checks `listeners.isNotEmpty()`, which stays `true` even when Ruta is in the background (`onStop`) and no scooter is connected.
- **User-visible effect:** Ruta polls `GPS_PROVIDER` and `NETWORK_PROVIDER` at 1 Hz in the background whenever Google Maps is navigating, even when no scooter is connected, draining battery unnecessarily.
- **Severity:** **P2** (degraded battery life / idle GPS use)
- **Evidence:** **PROVEN FROM CODE**
- **How to measure:** Run `adb shell dumpsys location` or Android Studio Energy Profiler while Google Maps navigation is active, Ruta is backgrounded (`onStop`), and no scooter is connected; observe active `1000 ms` location requests from `dev.codesurgen.ruta`.
- **Proposed fix:** Register `MainActivity.navListener` in `onStart()` and remove it in `onStop()`. When a scooter is connected, `ScooterConnection` / `IqubeAdapter` keeps `NavBridge` subscribed; when Ruta is in front, `MainActivity` is subscribed.
- **Regression risk:** Low; `MainActivity` only renders UI when `visible` (`onStart`..`onStop`), and `feedCluster()` only needs to run while a scooter link is active.

---

### Finding 5 — `MainActivity.kt:354, 2441-2448` (P2)
- **File:Line:** `MainActivity.kt:354`, `MainActivity.kt:2441-2448`
- **Trigger:** `onCreate` launches `ui.launch { while (isActive) { tick(); delay(1_000) } }` for the entire Activity lifetime until `onDestroy`. When Ruta is in the background (`!visible`) and completely idle (`current.phase == LinkPhase.IDLE && !current.reconnecting && !Demo.active`), the coroutine still wakes up on the main thread every 1,000 ms.
- **User-visible effect:** Needless 1 Hz main-thread wakeups in the background while disconnected and idle, increasing battery drain.
- **Severity:** **P2** (degraded battery life / idle wakeups)
- **Evidence:** **PROVEN FROM CODE**
- **How to measure:** Profile main-looper wakeups with Android Studio CPU Profiler or `adb shell dumpsys batterystats` while Ruta is backgrounded and disconnected.
- **Proposed fix:** Pause/cancel the 1 Hz ticker in `onStop()` when `current.phase == LinkPhase.IDLE && !current.reconnecting && !Demo.active`, and ensure it is running in `onStart()` and whenever a connection starts.
- **Regression risk:** Low; `RideInputs.link` is also updated synchronously on `startConnection`, `onConnected`, and `onEnded`.

---

### Finding 6 — `Onboarding.kt:1563` (P3)
- **File:Line:** `Onboarding.kt:1563`
- **Trigger:** `SignalBarsView.onDraw` allocates `floatArrayOf(dpf(5f), dpf(8.5f), dpf(12f), dpf(15.5f))` on every draw pass (violates `CONTRIBUTING.md`: "`onDraw` allocates nothing").
- **User-visible effect:** Minor GC allocation churn when BLE scan results update or scroll in Onboarding / Add scooter.
- **Severity:** **P3** (minor performance)
- **Evidence:** **PROVEN FROM CODE**
- **How to measure:** Record allocations in Android Studio Memory Profiler while scrolling or receiving BLE scan updates on the Find scooter screen.
- **Proposed fix:** Preallocate `private val heights = floatArrayOf(dpf(5f), dpf(8.5f), dpf(12f), dpf(15.5f))` as a property on `SignalBarsView`.
- **Regression risk:** None.

---

### Finding 7 — `MainActivity.kt:351` & `TelemetryStore.kt:333` (P3)
- **File:Line:** `MainActivity.kt:351`, `TelemetryStore.kt:333`
- **Trigger:** `MainActivity.kt:351` runs `runCatching { telemetry.prune(System.currentTimeMillis()) }` with no `.onFailure`; `TelemetryStore.kt:333` catches `Exception` and silently falls back to `RangeEfficiency.defaultFor(profile)` without logging.
- **User-visible effect:** Storage/SQLite errors during startup prune or range-efficiency calculation are invisible in `DiagLog`, making troubleshooting harder.
- **Severity:** **P3** (minor: hidden failure in diagnostics log)
- **Evidence:** **PROVEN FROM CODE**
- **Proposed fix:** Log exceptions (`e.javaClass.simpleName`: `e.message`) to `DiagLog` without logging any personal identifiers or coordinates.
- **Regression risk:** None.

---

### Finding 8 — `TelemetryStore.kt:291` (P3)
- **File:Line:** `TelemetryStore.kt:291`
- **Trigger:** `rideStats(sinceMs, scope)` calls `rides(Int.MAX_VALUE, sinceMs, scope)` and computes `RideMath.stats(...)` in Kotlin, loading every `Ride` row in the range into memory instead of aggregating in SQLite. (Bounded to 1 year by `prune()`.)
- **User-visible effect:** Extra memory and SQLite cursor work when opening Insights with a large ride history.
- **Severity:** **P3** (minor)
- **Evidence:** **PROVEN FROM CODE**
- **How to measure:** Benchmark `TelemetryStore.rideStats` on a seeded 1,000-ride database using Android Studio CPU/Memory Profiler.
- **Proposed fix:** Compute `COUNT(*)`, `TOTAL(distance_m)`, and `MAX(peak_kmh)` directly via a single SQLite aggregate query.
- **Regression risk:** Low; verify parity with `RideMath.stats` via host tests/schema tests.
