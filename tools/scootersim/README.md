# ScooterSim: a fake scooter on a second emulator

ScooterSim is a small Android app for testing only. It runs a `BluetoothGattServer` and a
`BluetoothLeAdvertiser`, so Ruta on a **second** emulator talks to it over the emulator's virtual
Bluetooth (netsim). Ruta's real Bluetooth code runs unchanged: scan, connect, bond, discovery,
writes, notifications and indications. Ruta's in-app QA simulator (`--es sim iqube`) is different:
it replaces the radio with an in-process peer.

It is not part of Ruta. Ruta's sources, manifest, permissions and build stay as they are. The
`BLUETOOTH_CONNECT` and `BLUETOOTH_ADVERTISE` permissions are in ScooterSim's own manifest only.
The app makes no network calls and uses no reflection.

| Mode (`--es mode`) | Emulates | Source of truth |
|---|---|---|
| `vida` | Hero Vida TCU `HMC_SIM0001` for Ruta's `ScooterConnection` | `docs/protocols/hero-vida.md` |
| `iqube` | TVS iQube `TVSiQUBESIM00`: scripted ride at about 3 Hz | `docs/protocols/tvs-iqube.md` (clean room), through Ruta's pure `SimIqube.kt` |
| `iqube_quiet` | iQube that streams only after a clock frame (spec U2) | same |
| `iqube_storm` | iQube that drops each link about 1.5 s after connect (spec S9); the drop reaches Ruta about 0.5 s later | same |
| `off` | stops the server and advertising, and restores the adapter name | |

Other extras: `--es security open|encrypted|mitm` (default `open`, see "Bonding" below) and
`--es press <key>` (Vida handlebar: `next`, `previous`, `play`, `mute`, `volup`, `voldown`,
`accept`, `reject`, `voice`, `none`). The screen shows the mode, link state, what the scooter's
display would show and the last frames received. Everything is also logged to logcat with the
tag `ScooterSim`.

**Vida mode** offers service one (0x0101–0x0105), service three "ICBT" (0x0301–0x0307) and a stats
service (0x0401/0x0402). The stats service UUID is synthetic because hero-vida.md only gives its
prefix, and Ruta finds those two characteristics by UUID in any service. **The AES command service
two (0x0201–0x0203) is not implemented or exposed.** The TCU heartbeat runs every 5 s, and the sim
checks that Ruta answers with the counter + 1. BMS frames (tag 1) stream about twice a second after
Ruta's stats request. Other stats tags answer once with a raw frame. Vehicle state follows
Ruta's `SimRide` script: parked, ignition on, riding, parked, charging. During each ride the sim
sends scripted handlebar indications (next, previous, volume up, play/pause). Every write is decoded
(phone status, caller, turn-by-turn, music, song, voice, stats request), and a wrong length is
marked `!!`. IMEI and VIN are placeholders.

**iQube modes** are G1–G3 with no pairing (S1) and one central at a time (S8). Each frame Ruta
writes is logged as `RX <row> <decoded> · <hex>`, with `!! <rule>` when it breaks a spec row
(F1, F2, F4, F7, C1, C8, H1, H3, N1–N12).

## Build

```sh
bash tools/scootersim/build.sh               # -> tools/scootersim/build/scootersim.apk
bash tools/scootersim/build.sh --test        # host tests: the peers against Ruta's codecs
bash tools/scootersim/build.sh --compile-only
```

The build mirrors Ruta's `build.sh`: kotlinc → d8 → aapt2 → zipalign → apksigner, with no Gradle.
It compiles every *pure* Ruta root file (same rule as `test.sh`) plus `tools/scootersim/src/*.kt`.
It signs with a **debug** key generated on first use at `tools/scootersim/build/debug.keystore`,
with a random password in `build/debug.pass`. Both are git-ignored and never committed. Delete
`build/` to get a new key, then uninstall the old APK.

## Two-emulator procedure

The examples use these serials: **Ruta on `emulator-5554` (AVD `poco_361`)** and **ScooterSim on
`emulator-5556` (AVD `poco_test`)**. Set `EMU=~/Library/Android/sdk/emulator/emulator`.

### 1. Start both AVDs

Use two terminals, or `&`:

```sh
$EMU -avd poco_361  -port 5554 &
$EMU -avd poco_test -port 5556 &
adb -s emulator-5554 wait-for-device; adb -s emulator-5556 wait-for-device
until [ "$(adb -s emulator-5554 shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done
until [ "$(adb -s emulator-5556 shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done
```

Headless works too: add `-no-window -no-audio -no-boot-anim -no-snapshot-save`.

netsim is the default virtual Bluetooth for this emulator (37.x). The first emulator starts
`netsimd` and the second joins it, so both radios share one virtual air (verified with emulator
37.2.12 and two API 36 images: no extra flags needed; the second emulator's log says "Activated
packet streamer for bluetooth emulation"). If an older setup falls back to another stack, add
`-packet-streamer-endpoint default` to both commands. Do not start the same AVD twice; that would
need `-read-only`.

### 2. Turn Bluetooth on and check that the two see each other

```sh
for s in emulator-5554 emulator-5556; do adb -s $s shell cmd bluetooth_manager enable; done
for s in emulator-5554 emulator-5556; do echo "$s: $(adb -s $s shell settings get global bluetooth_on)"; done   # 1 = on
pgrep -fl netsimd          # exactly one netsimd, shared by both emulators
```

To check that each emulator can see the other, open Settings › Connected devices › Pair new
device on `emulator-5554`. The other emulator's device name should appear. You can also skip this
check: once ScooterSim advertises (step 4), `HMC_SIM0001` appears in that list and in Ruta's scan.
Press Back. Do not pair from Settings unless you choose option B in step 5.

### 3. Install

```sh
bash tools/scootersim/build.sh
adb -s emulator-5556 install -r -g tools/scootersim/build/scootersim.apk     # -g grants its runtime permissions
adb -s emulator-5554 install -r -g dist/ruta-<version>.apk                   # your own signed Ruta build
```

If you installed without `-g`, grant the permissions by hand:

```sh
adb -s emulator-5556 shell pm grant dev.codesurgen.ruta.scootersim android.permission.BLUETOOTH_CONNECT
adb -s emulator-5556 shell pm grant dev.codesurgen.ruta.scootersim android.permission.BLUETOOTH_ADVERTISE
for p in BLUETOOTH_SCAN BLUETOOTH_CONNECT ACCESS_FINE_LOCATION POST_NOTIFICATIONS READ_PHONE_STATE READ_CALL_LOG READ_CONTACTS ANSWER_PHONE_CALLS; do
  adb -s emulator-5554 shell pm grant dev.codesurgen.ruta android.permission.$p; done
```

Ruta's APK comes from `bash build.sh` with your own release key (see `bash build.sh --help`). An
`--unsigned` build cannot be installed.

### 4. Start the simulator and watch both logs

```sh
adb -s emulator-5556 shell am start -n dev.codesurgen.ruta.scootersim/.ScooterSimActivity --es mode vida
adb -s emulator-5556 logcat -s ScooterSim      # terminal A: "GATT server ready", "Advertising as HMC_SIM0001"
adb -s emulator-5554 logcat -s Ruta            # terminal B: Ruta's diagnostics log
```

ScooterSim renames the emulator's Bluetooth adapter to the scooter name, because the advert
carries the adapter name. The old name comes back with `--es mode off` or when the activity is
destroyed. A `force-stop` skips that step.

### 5. Hero Vida: connect Ruta

On `emulator-5554`, open Ruta, go through onboarding (or More › Add scooter) and pick
**HMC_SIM0001** (chip "Vida"). A scan with a single row selects it already, so Continue goes
straight on.

**Bonding.** Ruta always bonds a Vida that is not yet paired. It calls `createBond()` before
discovery and waits up to 90 s, and this simulator does not change that behaviour. An Android
peripheral cannot set a fixed PIN; no app API exists for it. So between two emulators the bond is
LE numeric comparison (or Just Works), not the scooter PIN:

- In the PIN step, type any 4–8 digits (e.g. `1234`). Ruta's PIN responder only answers PIN-type
  requests, so it logs "Android asks to confirm; no PIN needed" and Android shows its own dialog.
- Both sides must confirm the same 6-digit code, **within about 30 s** (SMP timeout). Slower, and
  Ruta reports "Pairing didn't finish" (bond reason 9). ScooterSim logs the code it received.
  On `emulator-5554` (Ruta) Android shows a "Check pairing codes" dialog (Settings' buttons
  `positive_button` / `negative_button`). On `emulator-5556` (the peripheral) it arrives as a
  **"Pairing request" notification**, not a dialog, even with ScooterSim in front: open the shade,
  tap "Pair & connect", then Pair in the dialog that follows. Start the script on both emulators
  right after tapping Pair in Ruta; it handles both cases:

  ```sh
  bash tools/scootersim/accept-pairing.sh emulator-5556 & bash tools/scootersim/accept-pairing.sh emulator-5554; wait
  ```

  The script polls `uiautomator dump`, opens a "Pairing request" notification if there is one and
  taps the dialog's Pair/OK button.
- **If pairing fails, prefer "Choose another".** After a link ended, the simulator's address may
  have changed (see Notes), so "Try again" can dial the old address and time out ("Couldn't reach
  the scooter", GATT 147). A finished scan drops rows it no longer heard, so pick the HMC_SIM0001 row
  it shows.
- **Option B:** pair first in Settings › Pair new device on `emulator-5554` and accept both dialogs.
  Ruta then sees the scooter as bonded and skips the bond step.

**Security modes.** With `open` (the default), the attributes need no encryption. Once the bond
exists, or if netsim's SMP misbehaves after bonding, the GATT flow still works, and so do other
centrals (e.g. nRF Connect) without pairing. With `encrypted` or `mitm`, every attribute and CCCD
requires an encrypted (or MITM-authenticated) link, like a TCU that insists on its bond: an
unbonded central gets "insufficient authentication". `mitm` with two emulators usually needs the
numeric-comparison dialogs above. **Verified over netsim** (emulator 37.2.12, API 36): Ruta's
`createBond()` → numeric comparison on both sides → "Bonded" → full link. With that bond in place,
`encrypted` and `mitm` reconnect without any dialog. A first bond made directly under `encrypted`
or `mitm` was not tried (the bond above already existed).

After the bond, check the expected sequence in terminal A:

```
Bond with …: bonded · MTU 517 · CCCD 0x0104 on · Read 0x0101 (53 bytes)
RX 0x0103 heartbeat: reply 1 (stage A, ok) · RX 0x0103 heartbeat: reply 2 (ok)
CCCD 0x0105 on · RX 0x0102 os: Android · Read 0x0105
CCCD 0x0402 on · CCCD 0x0306 on · RX 0x0401 stats request: tag 1 on, period 200 ms
RX 0x0301 phone status: 16:20:15, phone connected, … (every second)
```

Android 14+ negotiates MTU 517 whatever Ruta asks for (247). `reply 1 (stage A)` is Ruta's first
stage-A heartbeat (always 1, see hero-vida.md), accepted as such; every later reply must be the
TCU counter + 1.

Ruta shows live charge, range estimate, temperature and health, and both packs ("F" / "R"): each
pack's energy (SOE) equals its charge, so Ruta's sleeping-pack rule (`ReadingRules.asleep`,
SOC − SOE > 25) keeps them.

Drive the cluster channel from `emulator-5554`:

| What | How | Sim shows |
|---|---|---|
| Incoming call | `adb -s emulator-5554 emu gsm call 5551234` (then `emu gsm cancel 5551234`) | 0x0301 call incoming, 0x0302 caller |
| Turn-by-turn | Ruta › More › Diagnostics › Display test (or the road-name width test) | 0x0303 frames, then the exit frame |
| Music | play any media on `emulator-5554` (see "Phone stand-ins" below) | 0x0304 / 0x0305 |
| Sender alert | More › Alerts › "Show who messaged" on, media paused, then `adb -s emulator-5554 emu sms send 5550001 hi` | 0x0305 "SMS" / "New message" (a number is never sent), then the previous song after about 8 s |
| Handlebar | `adb -s emulator-5556 shell am start -n dev.codesurgen.ruta.scootersim/.ScooterSimActivity --es press next` (or the buttons on the sim screen) | indication on 0x0306; Ruta logs `Handlebar F0 08 00: …` |

### 6. TVS iQube: connect Ruta (Experimental)

```sh
adb -s emulator-5556 shell am start -n dev.codesurgen.ruta.scootersim/.ScooterSimActivity --es mode iqube
```

In Ruta, turn on More › Experimental › "TVS iQube support", then add a scooter. On a fresh
install (Welcome screen) More is reached through "Explore demo": More › Experimental › TVS iQube
support, then the Demo chip › Exit demo, then Continue. The scan lists
**TVSiQUBESIM00** with the chip "TVS (unverified)". There is no PIN step and no bonding (S1).
After the G6 check, terminal A shows the frames Ruta writes, each decoded with its spec row, and
Ruta shows charge, range, odometer and ignition from the scripted ride. Try:

- `--es mode iqube_quiet`: streams only after Ruta's clock frame (U2), so this tests Ruta's
  5 s listen, then the heartbeat.
- `--es mode iqube_storm`: drops each link about 1.5 s after connect (S9) to test Ruta's reconnect
  backoff (K10). **Verified over netsim:** after three drops Ruta waits 60 s; Home's chip reads
  "Waiting" and its scooter sheet and a snackbar say "Unplug the charger or switch the ignition off".
  How the sim drops a link: `cancelConnection` alone does nothing to a link the central opened
  (Android only disconnects a link no local app holds, and the server never held it), so the sim
  first takes a hold with `BluetoothGattServer.connect(device, false)` and releases it. Over netsim
  the link can outlive even that, so 0.5 s later the sim closes its GATT server, which ends the link,
  and serves the same table on a new one ("restarting the GATT server to end it").
- `--es mode iqube --es security encrypted`: the "scooter" demands pairing (U1), because its
  CCCD and G3 need an encrypted link. Ruta must not answer it (`PinGuard`: the PIN responder
  never answers for an Open brand). Android may show its own pairing dialog on `emulator-5554`;
  decline it. Then check in Ruta's log that the link fails instead of writing anything. Note:
  `IqubeAdapter` has no dedicated "asked for pairing" message yet (plan §3.4). This only tests
  something on a pair of emulators that were **never bonded**: after a Vida bond the link is
  encrypted already, and the iQube connects and streams normally.
- The emulator's phone stand-ins (a call, media, a message) feed the call, music and message cards
  (C3–C5). Directions and the hello frame are not sent; their rows are not radio-enabled in Ruta.
  Ruta's `--es sim_*` extras work only with its in-app simulator, not with ScooterSim (and only while
  Ruta's More › Diagnostics › Developer › Allow test intents is on).

### Phone stand-ins on `emulator-5554` (both brands)

```sh
A="adb -s emulator-5554"
$A shell cmd notification allow_listener dev.codesurgen.ruta/dev.codesurgen.ruta.MapsNavigationListener  # music, messages
$A emu gsm call 5551234; sleep 6; $A emu gsm cancel 5551234                                             # call
$A emu sms send 5550001 hi                                                                               # message
python3 -c 'import wave;w=wave.open("/tmp/tone.wav","wb");w.setnchannels(1);w.setsampwidth(2);w.setframerate(8000);w.writeframes(bytes(8000*240));w.close()'
$A push /tmp/tone.wav /sdcard/Music/Night_Drive.wav
$A shell am start -n com.android.chrome/com.google.android.apps.chrome.Main -a android.intent.action.VIEW -d file:///sdcard/Music/Night_Drive.wav
```

Chrome asks once for audio access and offers notifications (Allow, No thanks); then tap play. Its
media session drives music frames. The YouTube Music preview player that a plain `VIEW audio/*`
intent opens has no media session, so Ruta sees no music.

### 7. Notes and limits

- **Address.** Android advertises from a resolvable private address (an app cannot choose a public
  or static one without `BLUETOOTH_PRIVILEGED`). The sim keeps **one advertising set** for the
  process and only enables and disables it, so `--es mode` switches and `off`/on no longer start a
  new set with a new address (the legacy `startAdvertising` did). Android still gives the set a new
  address after a central was connected to it (its log: `handle_set_terminated: Reenable
  advertising`) and every ~15 min. A bonded scooter is resolved through its bond (verified:
  reconnects); an unbonded iQube saved by MAC may not be found again after a link ended ("Couldn't
  reach the scooter. Check that it is on and nearby…"): scan and add it again (the new row is
  named "My scooter 2", …). Spec U12 in practice. Not verified on unbonded emulators (these two are
  bonded from the Vida run, so the identity address resolves).
- **One central at a time.** A second central is disconnected (S8 / "close the maker's app").
  Advertising stops while a central is connected and restarts when it leaves.
- **MTU.** Notifications longer than MTU − 3 are cut. A 26-byte BMS frame needs the MTU 247 that
  Ruta requests; the sim logs a note when it has to cut one.
- **Stop:** `--es mode off`, or press Back. Switching `--es mode` while running ends the link
  first (verified: Ruta sees GATT 19 and reconnects to the new table, MTU 517 again); a link the new
  server still reports before its table is ready is ended too ("left over from the last mode").
- **One radio, two brands.** After a Vida bond, the sim emulator's identity is bonded on
  `emulator-5554`; in `iqube` mode its scan row reads "paired", and adding it saves the iQube on the
  Vida's address. Ruta then ends the Vida link that was retrying it and connects the iQube
  (verified). Saving it back as a Vida needs Forget first (`Scooters.save` never turns a saved
  non-Vida brand back into a PIN brand).
- **Verified** on emulator 37.2.12 with two API 36 AVDs (one netsimd): iQube scan, connect,
  live telemetry, call/message/music frames and handlebar presses; Vida bond (numeric comparison),
  link handshake, BMS, call, music, sender alert, turn-by-turn, handlebar, heartbeat-loss reconnect,
  and `encrypted`/`mitm` with an existing bond; `iqube_storm` (S9 drops, K10 backoff) and mode
  switches with Ruta connected. Not verified: `iqube_quiet`, iQube U1 on unbonded
  emulators, a first bond under `encrypted`/`mitm`.
