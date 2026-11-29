#!/usr/bin/env bash
# Taps "Pair" on Android's Bluetooth pairing dialog of one emulator (test tool for ScooterSim).
#   bash tools/scootersim/accept-pairing.sh emulator-5554 [seconds to wait, default 30]
# Run it for each emulator that shows a pairing dialog (with two Androids, usually both: numeric
# comparison asks to confirm the same 6-digit code on each side). Only use it on your own emulators.
# The central (Ruta) gets Settings' dialog (positive_button); the peripheral (ScooterSim) gets a
# "Pairing request" notification first, which this script opens ("Pair & connect") before the dialog.
set -euo pipefail
serial="${1:?usage: accept-pairing.sh <adb serial> [seconds]}"
wait_s="${2:-30}"
adb="${ADB:-adb}"
deadline=$(( $(date +%s) + wait_s ))
while (( $(date +%s) < deadline )); do
    xml="$("$adb" -s "$serial" exec-out uiautomator dump /dev/tty 2>/dev/null || true)"
    # Positive button of the pairing dialog: android:id/button1, labelled Pair / OK / Allow / Confirm.
    bounds="$(printf '%s' "$xml" | python3 -I -c '
import re, sys
xml = sys.stdin.read()
for node in re.findall(r"<node [^>]*>", xml):
    text = re.search(r" text=\"([^\"]*)\"", node)
    rid = re.search(r" resource-id=\"([^\"]*)\"", node)
    b = re.search(r" bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", node)
    if not (text and b):
        continue
    label = text.group(1).strip().lower()
    x1, y1, x2, y2 = map(int, b.groups())
    centre = "%d %d" % ((x1 + x2) // 2, (y1 + y2) // 2)
    button = rid is None or rid.group(1) in ("android:id/button1", "") or rid.group(1).endswith(":id/positive_button")
    if label in ("pair", "ok", "allow", "confirm") and button:
        print("dialog", centre)
        break
    if label.startswith("pair &amp; connect") or label.startswith("pair & connect"):
        print("notification", centre)
        break
')"
    kind="${bounds%% *}"; point="${bounds#* }"
    if [[ "$kind" == dialog ]]; then
        # shellcheck disable=SC2086
        "$adb" -s "$serial" shell input tap $point
        echo "accept-pairing: tapped the pairing button on $serial at $point"
        exit 0
    elif [[ "$kind" == notification ]]; then
        # shellcheck disable=SC2086
        "$adb" -s "$serial" shell input tap $point
        echo "accept-pairing: opened the pairing notification on $serial"
        sleep 1; continue
    elif "$adb" -s "$serial" shell dumpsys notification --noredact 2>/dev/null | grep -q 'android.title=String (Pairing request)'; then
        "$adb" -s "$serial" shell cmd statusbar expand-notifications
    fi
    sleep 1
done
echo "accept-pairing: no pairing dialog on $serial within ${wait_s}s" >&2
exit 1
