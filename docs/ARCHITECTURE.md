# Ruta architecture: one app, several scooter brands

Ruta started as a Hero Vida companion. Multi-brand support puts every brand behind one small
model so the screens never ask "which brand is this?", only "what can this scooter do?". Hero
Vida is the supported brand; TVS iQube is experimental (More › Experimental, off by default):
telemetry, music, call and sender cards, handlebar buttons. iQube directions, the place line and the hello frame
stay off the radio until their spec rows are confirmed on a tester's scooter
(docs/protocols/tvs-iqube.md §0); their vendor-app-derived bytes are not in the app at all, only in
tests (`IqubeUnverifiedFrames`, implemented in tests/ only, pinned by `InvariantTest`).
For a Vida rider nothing changes: same frames on the radio, same timings, same screens. The only
new thing they see is a "Vida" chip on scan rows.

Layout is unchanged: flat root `.kt` files, no Gradle. `test.sh` host-tests every *pure* file
(no `android.`/`androidx.` reference). The rule: **models, profiles, codecs and screen decisions
are pure; only GATT adapters and views touch Android.**

## The layers

```
 Screens (HomeScreen, NavigateScreen, InsightsScreen, MoreScreen, Onboarding, InstrumentCluster)
   │  read host.caps / host.profile, decide with CapsUi (pure)
   ▼
 Host (MainActivity)  ── profile = BrandRegistry.of(activeScooter.brand); caps = profile.caps
   │  uses one VehicleAdapter at a time, picked by brand (adapterFor)
   ▼
 VehicleAdapter  ──────────────── HeroVidaAdapter → ScooterConnection (unchanged Hero driver)
   │                         └─── IqubeAdapter → IqubeCodec (pure; frames, allowlist, telemetry)
   │  VehicleEvents: status, log, telemetry(TelemetryEvent), connected, ended
   │  ClusterSink: phone / nav / call / music / message cues → ClusterCodec → OutFrame → WritePolicy
   │  (WritePolicy.checked() is the runtime gate for GattTransport adapters (iQube); Vida: static tests)
   ▼
 GattTransport (pure seam) ──── AndroidGattTransport (phone) / SimulatedGatt (host tests)
                           └─── SimTransport → SimIqube (QA simulator, `--es sim iqube`; host tests)
```

## Files

| File | Pure | What it holds |
|---|---|---|
| `Vehicle.kt` | yes | `Brand`, `Advert`, `MatchStrength`, `PairingMethod`, `Capabilities`, `NavLimits`, `BrandCopy`, `WritePolicy`, `BrandProfile`, telemetry types (`TelemetryEvent`, `VehicleStatus`, `ScooterInfo`, `VehicleSnapshot`), cluster cue types (`Maneuver`, `NavCue`, `CallCue`, …), `ClusterSink`, `ClusterCodec`, `OutFrame`, `VehicleEvents`, `VehicleAdapter`; also the link and battery types every brand shares (`LinkPhase`, `ClusterFeed`, `PackSnapshot`, `BatterySnapshot`, `DriveState`) |
| `Brands.kt` | yes | `HeroVidaProfile`, `IqubeProfile` (stub), `BrandRegistry`, `mayAutoConnect` |
| `CapsUi.kt` | yes | `Feature` and every screen decision made from caps: pack arcs, chart packs, which readings a brand reports, feature rows, road preview width, PIN step, Experimental-off rule, Welcome and About copy |
| `GattTransport.kt` | yes | the radio operations an adapter needs, without Android types |
| `AndroidGattTransport.kt` | no | `GattTransport` on a real `BluetoothGatt` (for new adapters) |
| `HeroVidaAdapter.kt` | no | Hero Vida behind `VehicleAdapter`, delegating to `ScooterConnection` |
| `IqubeCodec.kt` | yes | iQube framing, masking, per-kind encoders behind one allowlist gate, telemetry decoder, button edges, arrow table (empty until own cluster tests) |
| `IqubeAdapter.kt` | yes | iQube session on `GattTransport` with injected timers: 5 s write-free listen, heartbeat only if needed, liveness, reconnect and charger backoff, parked policy, cluster cadences, arrow sweep. Host-tested by `IqubeAdapterTest` |
| `SimTransport.kt` | yes | `GattTransport` backed by an in-process `SimPeripheral` (one operation at a time, answers on the main-thread timers, nothing after `close`); `Sim`, the QA switch |
| `SimIqube.kt` | yes | simulated iQube from the spec alone: advert, G1-G3, ~3 Hz scripted ride (`SimRide`), hello ack, every received frame decoded and checked; variants for U2 and S9 |
| `TelemetrySchema.kt` | yes | history DDL, v8 migration, per-scooter query rule, brand filter for data fixes |
| `PairingLogic.kt` | yes | scan rows (`ScanCandidate.brand`, chip), `PinGuard` (never answer a PIN request for an Open brand), onboarding step order |
| `docs/protocols/` | | `hero-vida.md` (what Ruta uses on a Vida), `tvs-iqube.md` (clean-room spec) |

## Brands and profiles

A `Brand` id (`hero_vida`, `tvs_iqube`) is stored in prefs and history; never rename one. Each
brand has one `BrandProfile`:

- **Recognising it.** `match(Advert)` gives `NONE`, `NAME` or `SERVICE` (a service UUID in the
  advert beats a name). `BrandRegistry.identify` picks the strongest match among the brands that
  are switched on. A `NAME` match proves the brand only when `nameIsConclusive` (Vida's `HMC_`
  prefix). Otherwise the scan row shows the "unverified" chip and `validate(gattTable)` decides
  after discovery.
- **Pairing.** `PairingMethod.Pin` (Vida: an Android bond answered with the rider's PIN) or
  `Open` (plain GATT, no bond, no PIN). `PinGuard` refuses to answer a pairing request for a MAC
  that advertised as an Open brand or is saved as one. Onboarding skips the PIN step for Open
  brands, and `mayAutoConnect` lets them auto-connect without a bond.
- **Writing.** `WritePolicy` denies by default and says what a brand may write. It is enforced at
  runtime (`checked()` before the radio) only by adapters built on `GattTransport` (P1 onwards);
  the iQube adapter does. Vida's `ScooterConnection` still writes to the radio directly,
  so for Vida the policy is pinned statically instead: `InvariantTest` checks every
  `ScooterConnection` write targets a characteristic in `HeroVidaProfile.WRITABLE` (Vida's
  plaintext characteristics) and keeps Hero AES service two (`0x0201`–`0x0203`) inside the Hero
  driver and never writable; `SimulatedGattTest` checks the policy refuses service two on a
  simulated Hero peer. Routing `ScooterConnection`'s writes through `checked()` changes Vida code,
  so it waits for a later phase. The iQube policy allows only G3 frames of the spec §10 kinds whose
  rows may reach the radio (`IqubeKind.onRadio`: heartbeat, call, message card, music); its
  never-send DataIds stay denied whatever later phases add.
- **Capabilities.** One static `Capabilities` per brand (later per model). This is the only
  thing screens read to decide what to show.
- **Copy.** `BrandCopy` holds the official app's name, the "close it" hint, PIN help (null for Open
  brands), the non-affiliation line and the scan chips. Plain text only: no logos, vendor fonts
  or colours.

## Capability-driven UI

`Host.profile` is the active scooter's profile (in demo mode, the demo scenario's). `Host.caps`
is its capabilities. Screens read them in `render()`, so switching to a scooter of another brand
updates them in place. The decisions live in `CapsUi` (host-tested by `CapsUiTest`). Vida's
capabilities give exactly the screens Ruta had before multi-brand:

| Screen | Decided from caps |
|---|---|
| Home cluster | `packCount` 2: front/rear arcs with "F"/"R" labels and tap targets. 1: both arcs show the total, no labels, a tap is "Battery". "est." follows the range estimate |
| Home tiles and chips | Battery health (`health`), Battery temp (`temperature`); ignition, handle lock, immobilised, speed limit, each by its flag. Front/rear rows in the explain sheets only with two packs |
| Insights | Temperature, Health and Balance cards by `temperature`, `health`, `packCount > 1`; chart series for pack 0 plus each pack |
| Navigate | Road preview cut at `nav.roadChars`; "Then" hint only with `sendsNextTurn`; display switch only with `nav`; setup row only with `displaySetupSteps` |
| More | Feature switches by what the display and handlebar can do; "Show who messaged" by `message`; "Change PIN" only for PIN brands; Diagnostics shows only the brand's `diagnostics` tools; About lists the non-affiliation line of each shown or saved brand |
| Onboarding | Text brand chip on each scan row; PIN step and PIN help only for PIN brands; display setup only with `displaySetupSteps`; Welcome copy names the brands only when Experimental is on |

**Experimental off** (critic 13). Experimental brands are matched, listed and connected only while
the rider has turned them on (`Host.experimentalOn`, More › Experimental › "TVS iQube support", prefs
key `exp_iqube`). A scooter of such a brand that is already saved is never hidden or deleted. It stays in
More › Scooters as a dimmed row ("Turn on the TVS iQube preview in More to use it") whose options keep Rename and
Forget. Its history stays in the database, and `startConnection` refuses it, with a snackbar when
the rider tapped and a log line when the attempt was automatic.

## Telemetry and storage

Adapters turn raw frames into neutral `TelemetryEvent`s (`Battery`, `Status`, `RangeKm`,
`OdometerKm`, `Charging`, `Button`, …). Raw codes and unit guesses never leave a driver. Today
MainActivity still reads Hero's raw `VehicleState`/`TcuInfo` (marked Hero-only) until each screen
moves to `VehicleStatus`.

Saved scooters carry `brand` and `model` (prefs keys `brand.$mac`, `model.$mac`; a missing key
reads as Hero Vida). History rows carry the scooter's address (schema v8, additive only). Legacy
rows belong to the first saved Vida and never show under another brand. Every data-fix migration
filters by brand (`TelemetrySchema`).

## Demo mode

`DemoScenario` carries a `BrandProfile` (all six scenarios are Hero Vida). `DemoData.history`
takes the profile and seeds only the readings that brand reports (`CapsUi.reports`). The rides
and charge curve are the same for every brand. `Demo.scooter` has the scenario's brand, so the
screens follow it like a real scooter.

## QA simulator (one emulator, no scooter)

Unlike demo mode (which replaces the link with numbers), the simulator keeps Ruta's real link and
swaps only the radio: `IqubeAdapter` → `SimTransport` → `SimIqube`, so scan, connect, discovery,
the G6 check, telemetry, the write queue and `IqubeProfile.writes` all run as on a phone.

- Started only by `adb shell am start -n dev.codesurgen.ruta/.MainActivity --es sim iqube`, and only
  while More › Diagnostics › Developer › Allow test intents is on (off by default; only that switch
  sets it, see CONTRIBUTING.md › Test intents): MainActivity is exported, so otherwise any app could
  switch the active scooter or put text on the display. `gateTestExtras` drops every QA extra
  (`demo`, `demo_seed`, `sim`, `sim_*`) before either handler sees it; `InvariantTest` pins that.
  Variants: `iqube`,
  `iqube_quiet` (streams only after the clock frame, U2), `iqube_storm` (charger + ignition, S9);
  `off` ends it. A fresh launch without the extra ends a left-over simulator and drops its saved
  scooter. `InvariantTest` pins that `Sim.start` is reached only from that intent, that the scan
  lists the simulated scooter only while it runs, and that its address never gets a radio transport.
- While it runs: Experimental is on for the session (the rider's setting is not written); the scan
  lists only the simulated scooter (`TVSiQUBESIM00`, address `02:51:4D:00:00:01`, name-only match,
  so the chip reads "TVS (unverified)"); its link needs no Bluetooth permission or radio; every top
  bar shows a "Sim" chip (state, what its display shows, "End simulator"); More › Diagnostics ›
  Simulator lists every frame it received, decoded, with any spec rule it breaks.
- Phone stand-ins for one emulator: `--es sim_call <name>|off`, `--es sim_music "<title> - <artist>"|off`,
  `--es sim_message "<App>: <Sender>"` enter `feedCluster` / the message path exactly where
  PhoneBridge does (real calls and SMS from the emulator console work too).
- Nothing it produces is stored: while the simulator's address is the scooter new rows would be
  stamped with, `TelemetryStore` writes no readings, rides or charging sessions (screens read history
  across scooters, so stamped rows would show under the Vida). Its live values show only while its
  link runs; ending it (or switching variant) clears them (`IqubeAdapter.forgetScooter`), and the
  shell goes back to the Vida link when the scooter active again is a Vida. That scooter is then as
  after a normal disconnect: its last-known values are reloaded from history and the launch
  auto-connect rule runs (not on a variant switch, a fresh launch, or "End" to try the demo). Its rides and link ends
  never save a parked spot. A restore after the process died while it ran drops its saved scooter
  too. Demo mode and the simulator exclude each other.
- `SimEndToEndTest` drives the same pair on virtual time and asserts snapshots and the exact frames
  the scooter received. There is no Vida simulator in the app: Vida's `ScooterConnection` does not use
  `GattTransport` (the test has a small Hero peer on `SimTransport` for the write policy only).

## Adding a brand

1. Write the protocol spec in `docs/protocols/<brand>.md` from your own captures (clean room: never
   from another app's code).
2. Add a `Brand` entry and a `BrandProfile` in `Brands.kt` (`experimental = true`, a default-deny
   `WritePolicy`, honest `Capabilities`), and register it in `BrandRegistry`.
3. Write the pure codec (framing, parsers, encoders with a per-frame-kind allowlist) and its host
   tests with your own vectors.
4. Write the adapter against `GattTransport`, emitting `TelemetryEvent`s, and pass every outgoing
   frame through `profile.writes.checked()` before `GattTransport` writes it. Test it end to end on
   the host with a simulated peer (`SimulatedGattTest`).
5. Wire the shell: add the brand to `MainActivity.adapterFor(brand)`. `startConnection` picks the
   link from it (letting go of the other brand's link first) and still refuses a brand the picked
   adapter does not drive (`adapterDrives`); each adapter's `connect` refuses it too (both pinned by
   `InvariantTest`). Feed its `ClusterSink` from `feedCluster` by capability.
6. The screens need no brand checks: if something must look different, add a capability and a
   `CapsUi` decision, with a test that Vida's value keeps today's UI.

## Invariants (tests)

- `InvariantTest`: service two stays in the Hero driver and is never writable; every
  `ScooterConnection` write targets an allowlisted characteristic; the Hero adapter and the shell
  refuse other brands' scooters; never-send DataIds
  can't be encoded; no network or reflection in multi-brand files; the model files stay pure; the
  manifest permission set and the load-bearing IDs (`vida_telemetry.db`, prefs names, Keystore
  alias, notification channel) don't change.
- `BrandRegistryTest`: Hero matching is identical to the old `isScooter`; experimental brands are
  invisible while off.
- `CapabilitiesTest` / `CapsUiTest`: Vida's capabilities reproduce the screens as they were;
  every profile is self-consistent.
- `TelemetrySchemaTest`, `ManeuverTest`, `SimulatedGattTest`: history rules, Hero turn-code
  round trip, connect-discover-validate-write on simulated peers.
- `SimEndToEndTest`: the real iQube adapter and codec against `SimIqube` through a scripted ride
  (snapshots, buttons, ignition, inferred charging, cluster frames byte for byte), the U2 and S9
  variants, and the simulator's own rules.
