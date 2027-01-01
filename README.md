# Ruta

**A free, open-source Android companion for electric scooters.** Ruta shows live battery and range,
records every ride, charts battery health, and puts Google Maps directions, music and calls on the
scooter's own display. Everything stays on your phone: no account, no cloud, no ads.

<p align="center">
  <img src="docs/screenshots/412x915/home.png" alt="Home cockpit screen showing 240-degree range arc, Front/Rear pack balance, metric tiles, and last ride in Ruta dark theme" width="24%">
  <img src="docs/screenshots/412x915/navigate.png" alt="Navigate screen showing live turn preview, distance, road name, arrival facts, range check chip, and Open Maps action" width="24%">
  <img src="docs/screenshots/412x915/rides.png" alt="Rides screen showing weekly summary and day-grouped ride rows with route thumbnails" width="24%">
  <img src="docs/screenshots/412x915/ride-detail.png" alt="Ride detail screen showing dot-grid route map, Open in Maps and Share actions, and 2x3 metric tiles" width="24%">
  <img src="docs/screenshots/412x915/insights.png" alt="Insights screen showing 24h/7d/30d segmented control, summary strip, battery hero chart, and health chart" width="24%">
  <img src="docs/screenshots/412x915/more.png" alt="More screen showing My scooters, Riding switches, Data tools, and fixed Ruta About row" width="24%">
  <img src="docs/screenshots/412x915/my-scooters.png" alt="My scooters and Appearance section showing brand badges, scooter transfer, and Dark/Light/System theme selector" width="24%">
  <img src="docs/screenshots/412x915/welcome.png" alt="Welcome onboarding screen with fixed 72 dp Ruta badge, three value rows, privacy line, and Continue/Explore demo buttons" width="24%">
</p>

<details>
<summary>Compact 360×800 dp dark set and light scheme contact sheet</summary>

<p align="center">
  <img src="docs/screenshots/360x800/home.png" alt="Home screen at 360x800 dp in dark theme" width="24%">
  <img src="docs/screenshots/360x800/navigate.png" alt="Navigate screen at 360x800 dp in dark theme" width="24%">
  <img src="docs/screenshots/360x800/rides.png" alt="Rides screen at 360x800 dp in dark theme" width="24%">
  <img src="docs/screenshots/360x800/ride-detail.png" alt="Ride detail screen at 360x800 dp in dark theme" width="24%">
  <img src="docs/screenshots/360x800/insights.png" alt="Insights screen at 360x800 dp in dark theme" width="24%">
  <img src="docs/screenshots/360x800/more.png" alt="More screen at 360x800 dp in dark theme" width="24%">
  <img src="docs/screenshots/360x800/my-scooters.png" alt="My scooters screen at 360x800 dp in dark theme" width="24%">
  <img src="docs/screenshots/360x800/welcome.png" alt="Welcome screen at 360x800 dp in dark theme" width="24%">
</p>

<p align="center">
  <img src="docs/screenshots/light-contact-sheet.png" alt="Light scheme contact sheet across all eight redesigned Ruta screens" width="100%">
</p>

</details>

<p align="center">
  <a href="https://github.com/umeshjha1998/ruta/raw/main/dist/ruta-1.1.0.apk"><b>Download the latest APK</b></a> ·
  Android 11+ · Apache-2.0
</p>

## Features

- **Live cluster & telemetry.** Speed, front and rear pack charge, estimated range, drive / standby / charging state, odometer, battery temperature, health, and learned efficiency (km per 1 %), plus "Full in" while charging.
- **Automatic connected-brand theming.** UI accent and surface roles automatically adapt to the connected scooter's brand metadata (`Hero VIDA`, `TVS iQube`, `Ola Electric`, `Ather Energy`, `Bajaj Chetak`, `Simple Energy`, `River Mobility`, `Ultraviolette`) and return to the neutral Ruta lime scheme when disconnected or unknown.
- **Light and dark schemes.** Cockpit-calm dark theme by default, with a token-matched light theme and System option under **More › Appearance › Theme**.
- **Directions on the scooter.** Turn arrow, distance, road name, arrival clock, and next-turn ("Then") preview from Google Maps, with a live **Range check** chip ("12 km spare", "Tight", or "Short by 4 km") and **Scooter display setup** / **Quick checks** sheets.
- **Music, calls & handlebar controls.** Song, artist, and volume on the scooter display; caller name, missed calls, optional message sender display, and answering or media control from the handlebar.
- **Rides & ride detail.** GPS-recorded trips with route thumbnails, day groups, dot-grid route map, start/end places, **Open in Maps**, text **Share**, **Delete** confirmation, and 2×3 stat tiles with interactive speed scrubbing.
- **Insights & charging sessions.** 24 h / 7 d / 30 d segmented periods for battery, distance, estimated range, temperature, health (fixed 5% y-step), pack balance, and charging sessions.
- **Saved scooters & transfer.** Manage multiple saved scooters under **More › My scooters** (connect, switch, rename, change encrypted PIN, forget, or export/import connection JSON).
- **Parking & alerts.** Remember where you parked with one-tap walking directions, plus configurable alerts for range warning, charge target (80 / 90 / 100 %), and charging stopped.
- **Demo mode & diagnostics.** Explore every screen without a scooter (`parked`, `riding`, `navigating`, `charging`, `call`, `music`), export all data to CSV, and inspect connection logs or run display/road/arrow tests in **More › Diagnostics**.

## Brand-aware theming

`BrandThemeRegistry` maps the active scooter's `Brand` metadata (never MAC addresses or PINs) to an accessible tonal palette across both dark and light schemes:

- **Fallback / Disconnected / Unknown:** Ruta Lime (`#B7F36B`).
- **Registered brands:** Hero VIDA (`#FF5722`), TVS iQube (`#2484C6`), Ola Electric (`#16AA51`), Ather Energy (`#56B33B`), Bajaj Chetak (`#47BCC8`), Simple Energy (`#FF3B30`), River Mobility (`#2B5B84`), and Ultraviolette (`#E62E2D`).
- The Ruta cookie badge remains fixed at `#B7F36B` with `#0E1A12` ink; brand monograms appear only in **More › My scooters**.

## Works with

- **Hero Vida** scooters with the Bluetooth telematics unit (TCU). Tested on a **VX2**.
- **TVS iQube (experimental preview):** turn on **More › Experimental › TVS iQube support** first.
- Android 11 or newer with Bluetooth LE. Google Maps for turn-by-turn directions.

## Install

1. Download [`ruta-1.1.0.apk`](https://github.com/umeshjha1998/ruta/raw/main/dist/ruta-1.1.0.apk) on your phone (or check [releases](https://github.com/umeshjha1998/ruta/releases), or build locally with `bash build.sh --unsigned`).
2. Open the file and allow your browser or file manager to **install unknown apps**.
3. If Play Protect blocks sideloading, tap **More details › Install anyway** (or temporarily toggle **Scan apps with Play Protect** in Play Store settings during install, then re-enable it).

Updates install over the top and keep your history when signed with the same key.

## First run & navigation setup

1. Close the official scooter app so it does not hold the Bluetooth link.
2. Open Ruta › **Continue** › allow **Nearby devices** (Location and Notifications are optional).
3. Pick your scooter from the scan list (or use **Enter address**), enter the scooter's Bluetooth PIN if not already paired in Android, and connect.
4. For turn-by-turn directions on the scooter display, enable the Navigation widget on the scooter (**Long-press toggle › Menu › Display › Widgets › Navigation › On**) and grant **Notification access** in **Navigate** (if greyed out on Android 13+, open **Settings › Apps › Ruta › ⋮ › Allow restricted settings**).

## Privacy & permissions

- **Offline & private:** No accounts, no analytics, no ads, no cloud, and no remote brand assets.
- **On-device storage:** Scooter PINs are encrypted via Android Keystore and never logged; IMEI, VIN, and coordinates are never logged.
- **Permissions:** Nearby devices (scooter link), Location (ride tracking, parking, distance countdown), Notifications (alerts and foreground ride service), Notification access (Maps directions and music), Phone & contacts (caller name and handlebar call actions). All optional except Nearby devices, manageable in **More › Permissions**.

## Accessibility & reduced motion

- Every interactive target is at least 48×48 dp, list rows are at least 56 dp, and values use tabular numerals with smaller baseline-aligned units.
- TalkBack announces value, unit, and state (for example, *"Range 61 kilometres, estimated"*).
- When `Settings.Global.ANIMATOR_DURATION_SCALE` is `0`, all pulses, fades, and ignition sweeps stop and values appear immediately.

## Development

Built with Gradle + Jetpack Compose (Material 3) and verified by `build.sh` and `test.sh`:

```sh
bash test.sh                  # JVM host unit tests (including BrandThemeTest)
bash build.sh --compile-only  # Kotlin/Compose compilation check
bash build.sh                 # Signed release APK + icon & APK verification
bash build.sh --unsigned      # Unsigned release APK
```

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), [docs/DESIGN.md](docs/DESIGN.md), [docs/UIKIT.md](docs/UIKIT.md), and [CONTRIBUTING.md](CONTRIBUTING.md).

## Licence & disclaimer

[Apache License 2.0](LICENSE). Third-party notices are in [NOTICE](NOTICE) and in **More › About › Licences**.

Ruta is an independent project, **not affiliated with, endorsed by or supported by any scooter manufacturer**. Ruta uses only unencrypted Bluetooth channels and never touches encrypted command services.

## Additional changes in this fork

- **Jetpack Compose redesign ("Cockpit calm, brand aware"):** Migrated Home, Navigate, Rides, Ride detail, Insights, More, My scooters, Welcome, and Permissions to Jetpack Compose with Material 3 Expressive components while retaining 100% feature parity and keeping Bluetooth/protocol/storage/tracking layers unchanged.
- **Automatic connected-brand theming:** Added `BrandThemeRegistry` supporting 8 scooter brands plus the Ruta lime fallback, automatically switching schemes on connect, scooter switch, and disconnect without restart.
- **Light & dark design tokens:** Added accessible dark and light palettes (`ThemeMode`: Dark, Light, System) with contrast-verified roles and animated transitions that respect reduced motion.
- **My scooters & onboarding polish:** Added local brand monogram badges in **More › My scooters**, scooter connection JSON export/import, launcher icon variants, and a calmer Welcome/Permissions flow.
- **Refreshed documentation & screenshots:** Updated `README.md`, `docs/DESIGN.md`, `docs/UIKIT.md`, `index.html`, and `docs/screenshots/` for both `360×800` and `412×915` dp.
