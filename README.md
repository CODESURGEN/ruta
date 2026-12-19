# Ruta

**A free, open-source Android companion for Hero Vida electric scooters.** Ruta shows live battery
and range, records every ride, charts battery health, and puts Google Maps directions, music and
calls on the scooter's own display. Everything stays on your phone: no account, no cloud, no ads.

<p align="center">
  <img src="docs/screenshots/home.png" alt="Home" width="32%">
  <img src="docs/screenshots/navigate.png" alt="Navigate" width="32%">
  <img src="docs/screenshots/rides.png" alt="Rides" width="32%">
  <img src="docs/screenshots/ride-detail.png" alt="Ride detail" width="32%">
  <img src="docs/screenshots/insights.png" alt="Insights" width="32%">
  <img src="docs/screenshots/onboarding.png" alt="Onboarding" width="32%">
</p>

<p align="center">
  <a href="https://github.com/CODESURGEN/ruta/releases/latest"><b>Download the latest APK</b></a> ·
  Android 11+ · about 2 MB · Apache-2.0
</p>

## Features

- 🛵 **Live cluster.** Speed, front and rear pack charge, range, drive / standby / charging.
- 🔋 **Battery you can read.** Health, temperature, efficiency (km per 1 %), "Full in" while charging.
- 🧭 **Directions on the scooter.** Turn arrow, distance, road name and arrival from Google Maps.
- ↪️ **Back-to-back turns.** "Then left" instead of the road name when Maps announces a second turn right after.
- ⛽ **Range check.** "12 km spare", "Tight" or "Short by 4 km" for the route you are on.
- 🎵 **Music.** Song, artist and volume on the display; handlebar buttons play, skip and change volume.
- 📞 **Calls.** Caller name on the display; answer or reject from the handlebar; missed calls and messages.
- 💬 **Show who messaged.** Optional (off by default): the sender's name on the music line when nothing is playing.
- 🗺️ **Ride receipts.** Rides recorded with the phone's GPS: route map, start and end, distance, speeds, battery used.
- 📈 **Insights.** 24 h / 7 d / 30 d charts for charge, range, temperature, health, pack balance and charging.
- 📍 **Find my scooter.** Remembers where you parked; one tap for walking directions.
- 🔔 **Alerts.** Charged to 80 / 90 / 100 %, charging stopped, not enough range for the route.
- 🔐 **Saved scooters.** Several scooters, each with its own PIN, stored encrypted on the phone.
- 🎨 **Material 3 Expressive.** Dynamic colour, big glanceable numbers, dark theme.
- 🧪 **Demo mode.** Try every screen without a scooter.
- 🧩 **TVS iQube (experimental preview).** Charge, range, odometer, ignition, handlebar buttons, and calls,
  messages and music on the display. Off by default: turn on **More › Experimental › TVS iQube support**.

## Works with

- Hero Vida scooters with the Bluetooth telematics unit (TCU). Tested on a **VX2**.
- **TVS iQube (experimental preview):** turn on **More › Experimental › TVS iQube support** first. Not yet
  confirmed on a real scooter; directions are not sent yet. Reports from iQube riders are welcome.
- Android 11 or newer with Bluetooth LE. Google Maps for directions.

Other Vida models may work; please open an issue with what you see.

## Install

1. Open the [latest release](https://github.com/CODESURGEN/ruta/releases/latest) on your phone and
   download `ruta-1.1.0.apk`.
2. Open the file. When Android asks, allow your browser (or file manager) to
   **install unknown apps**.
3. **Play Protect.** Ruta is not on Google Play and reads notifications (for Maps directions and
   music), so Play Protect may warn about it. If it offers **More details › Install anyway**, choose
   that. In India (and some other regions) Play Protect's enhanced fraud protection can instead
   **block** the install with no "Install anyway" option. Then:
   1. Open the **Play Store** › your profile picture › **Play Protect** › **Settings** (gear icon).
   2. Turn off **Scan apps with Play Protect**.
   3. Open the APK again and install it.
   4. Turn **Scan apps with Play Protect** back on.

   Developers can also install over USB with `adb install -r ruta-1.1.0.apk`.

Official APKs are signed with the Ruta release key, certificate SHA-256:
`CE:53:91:68:9D:03:E0:54:31:AE:4E:B1:A7:E7:82:7D:B1:2C:D3:CD:2C:3A:63:A5:11:76:7E:06:63:0E:BE:D3`
(check with `apksigner verify --print-certs ruta-1.1.0.apk`).

Updates install over the top and keep your history. An APK signed with a different key (for
example your own build) cannot update it.

## First run

1. Close the official Vida app (it holds the scooter's Bluetooth link).
2. Open Ruta › **Continue** › allow **Nearby devices** (Location and Notifications are optional).
3. Pick your scooter from the list (names start with `HMC_`). Not listed? Use **Enter address**.
4. Enter the scooter's **Bluetooth PIN**. You find it in the official Vida app: home screen ›
   **USE PIN**, while Bluetooth is disconnected. Already paired in Android? No PIN needed.
5. Ruta connects. From now on it reconnects by itself.

**Notification access greyed out?** On Android 13 and newer, apps installed from a browser or file
manager are "restricted": the **Ruta directions & music** switch under Notification access cannot
be turned on until you open **Settings › Apps › Ruta › ⋮ (top right) › Allow restricted settings**.
Then turn on Notification access again (Ruta's Navigate tab takes you there).

## Directions on the scooter display

Park the scooter before setup.

- **VX2 Go, including 3.4 kWh (LCD)** has no Navigation widget setting. Start with the phone steps below.
- **VX2 Plus (TFT)** has a widget setting. Hold the handlebar toggle. Select **Menu › Display › Widgets › Navigation** and turn it on.

See the [VIDA owner's manual](https://www.vidaworld.com/content/experience-fragments/vida/in/en/acpa_mod/topic/_6/sub_topics/d--speedometer-details/master.html) for the two display menus.

1. Close the VIDA app and connect the scooter to Ruta.
2. In Android settings, allow Google Maps to send navigation notifications.
3. In Ruta, open **Navigate**. Give Ruta **Notification access** and turn on **Scooter display**.
4. In Google Maps, select a destination and tap **Start**. Check the Android notification for the next turn.
   Ruta reads English directions. Location access lets Ruta update the distance between Maps instructions.

If the scooter shows no turn, run **More › Diagnostics › Display test** while parked.
Ruta sends a sample route for 40 seconds without Maps. The first instruction is a right turn in 250 m.

| Result | Next check |
|---|---|
| Test arrows appear, but Ruta shows no live turn | Check both notification settings above. Check for a turn in the Maps notification and in **Navigate**. |
| Ruta shows a turn with **Display off** | Turn on **Navigate › Scooter display**. |
| **Send failed** or missing navigation channel | Check the diagnostic log for `0303` and `0306`. |
| **Sent**, but the LCD stays blank | The Bluetooth write succeeded. It cannot confirm the LCD output. See the [VIDA display checks](docs/protocols/hero-vida.md#vx2-go-display-checks). |

## Demo mode

No scooter nearby? Tap **Explore demo** on the Welcome screen, or **More › Diagnostics › Demo mode**.
A **Demo** chip in the top bar switches scenario or exits:

`parked` · `riding` · `navigating` · `charging` · `call` · `music`

The demo never touches Bluetooth, posts no notifications and uses its own history, which is
deleted when you exit. Your rides and scooters are left alone.

## Privacy

- 📱 All data (rides, battery history, saved scooters) stays in Ruta's private storage on your phone.
- 🙅 No account, no analytics, no ads, no cloud.
- 🌐 The only network use is Android's Geocoder, to turn ride start, end and parking points into
  place names.
- 🔑 Scooter PINs are encrypted with an Android Keystore key. PINs, the IMEI and the VIN are never logged.
- 📤 Your data leaves the phone only when you export a CSV or share a diagnostics log yourself.
  Logs contain the scooter's Bluetooth name and address; remove them before posting a log publicly.

Permissions: Nearby devices (scooter link), Location (rides, parking, distance countdown),
Notifications (alerts and the ride notification), Notification access (Maps directions and music),
Phone and contacts (caller name, missed calls, answering from the handlebar). Everything except
Nearby devices is optional and can be changed under **More › Permissions**.

## Build from source

No Gradle: `build.sh` runs kotlinc › d8 › aapt2 › zipalign › apksigner.

Requirements: JDK 17+, Kotlin (`kotlinc` on `PATH`), Android SDK with `build-tools;36.0.0` and
`platforms;android-36`, Python 3.

```sh
bash test.sh                  # host tests on the JVM
bash build.sh --compile-only  # compile only, no signing key needed
bash build.sh                 # signed APK in dist/, checked by tests/check_apk.py
bash build.sh --unsigned      # same APK without a signature (what F-Droid builds), no key needed
```

A full build needs a signing key from `RUTA_KEYSTORE`, `RUTA_KEY_ALIAS`, `RUTA_KEYSTORE_PASS`
(and `RUTA_KEY_PASS` if different), set in the environment or a git-ignored `local.env`. Forks
set `RUTA_SIGNER_SHA256` to their own certificate's SHA-256. Details in
[CONTRIBUTING.md](CONTRIBUTING.md).

## Docs

- [docs/protocols/hero-vida.md](docs/protocols/hero-vida.md) — the Hero Vida Bluetooth protocol, as far as Ruta uses it
- [docs/protocols/tvs-iqube.md](docs/protocols/tvs-iqube.md) — TVS iQube protocol spec (experimental, clean-room)
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — the multi-brand model: profiles, capabilities, adapters
- [docs/DESIGN.md](docs/DESIGN.md) — design principles and screen spec
- [docs/UIKIT.md](docs/UIKIT.md) — the in-app UI kit (framework views, Material 3 Expressive)

## Contributing

Bug reports, scooter logs (with identifiers removed) and pull requests are welcome. Start with
[CONTRIBUTING.md](CONTRIBUTING.md).

## Support the project

If Ruta helps you, you can show some love via UPI: `repalamanideep54-1@okhdfcbank`

## Licence

[Apache License 2.0](LICENSE). Third-party notices are in [NOTICE](NOTICE) and in the app
(**More › About › Licences**).

TVS iQube protocol facts were first published by Muthu Kumar in
[iqube-ble-app](https://github.com/Mkumar0802/iqube-ble-app); Ruta's implementation is independent
and contains no code, text, tables or assets from that project (see [NOTICE](NOTICE)).

## Disclaimer

Ruta is an independent project, **not affiliated with, endorsed by or supported by Hero MotoCorp,
Vida or TVS Motor Company**. "Hero", "Vida", "TVS", "iQube", "TVS Connect" and "SmartXonnect" are
trademarks of their respective owners, used only to say which scooters Ruta works with. Ruta uses only
the scooter's unencrypted Bluetooth channels and never touches its encrypted command service, but
the scooter maker does not support it: use it at your own risk. Keep your eyes on the road; set
up navigation and music before you ride.
