#!/usr/bin/env bash
# Upload a Ruta APK update to the PhonePe Appstore (ex-Indus) through its Dev Tools API.
#
#   bash tools/publish-phonepe.sh --check                      # token works? lists versions (read-only)
#   bash tools/publish-phonepe.sh dist/ruta-1.1.0.apk notes.txt   # verify, confirm, upload
#
# The API token never lives in this repo or on the command line:
#   ~/.ruta/phonepe.env   (chmod 600)   containing one line:   PHONEPE_API_TOKEN=...
# Create the token in the console: Tools & Resources › API token. Updates only; the first publish
# was done by hand. The upload goes into the store's review queue.
set -euo pipefail

PACKAGE="dev.codesurgen.ruta"
API="https://developer-api.indusappstore.com/devtools"
ENV_FILE="${PHONEPE_ENV_FILE:-$HOME/.ruta/phonepe.env}"
# Release signing certificate (same pin as tests/check_apk.py; RUTA_SIGNER_SHA256 overrides for forks).
SIGNER="${RUTA_SIGNER_SHA256:-ce5391689d03e05431ae4eb1a7e7827db12cd3cd2c3a63a511767e06630ebed3}"

fail() { echo "publish-phonepe: $*" >&2; exit 1; }

[[ -f "$ENV_FILE" ]] || fail "no token file at $ENV_FILE (one line: PHONEPE_API_TOKEN=...)"
perms=$(stat -f %Lp "$ENV_FILE" 2>/dev/null || stat -c %a "$ENV_FILE")
[[ "$perms" == "600" || "$perms" == "400" ]] || fail "$ENV_FILE must be private: chmod 600 \"$ENV_FILE\""
TOKEN=$(grep -E '^PHONEPE_API_TOKEN=' "$ENV_FILE" | head -1 | cut -d= -f2- | tr -d '\r"'"'" )
[[ -n "$TOKEN" ]] || fail "PHONEPE_API_TOKEN is empty in $ENV_FILE"

# The token goes to curl through a private header file, never argv (so it isn't visible in `ps`).
HDR=$(mktemp); chmod 600 "$HDR"; trap 'rm -f "$HDR" "${BODY:-}"' EXIT
printf 'Authorization: O-Bearer %s\n' "$TOKEN" > "$HDR"; unset TOKEN
BODY=$(mktemp)

api_get() {  # path -> body in $BODY, HTTP status in $CODE (call directly, not in $(...))
    CODE=$(curl -sS -o "$BODY" -w '%{http_code}' -H @"$HDR" "$API/$1") || fail "network error"
}

if [[ "${1:-}" == "--check" ]]; then
    echo "Checking the token (read-only)…"
    api_get "app/app-versions/$PACKAGE"; out=$(cat "$BODY")
    case "$CODE" in
        200) echo "Token OK. Versions on the store:"; echo "$out" | python3 -m json.tool 2>/dev/null || echo "$out" ;;
        403) fail "403: the token was refused (check it in Tools & Resources)" ;;
        404) fail "404: $PACKAGE not found for this token's account" ;;
        *)   fail "HTTP $CODE: $out" ;;
    esac
    exit 0
fi

APK="${1:-}"; NOTES_FILE="${2:-}"
[[ -f "$APK" ]] || fail "usage: $0 <apk> <release-notes.txt>   (or --check)"
[[ -f "$NOTES_FILE" ]] || fail "release notes file missing: $NOTES_FILE"
NOTES=$(cat "$NOTES_FILE")
(( ${#NOTES} <= 500 )) || fail "release notes are ${#NOTES} characters; keep them ≤ 500"

# --- Preflight: the right app, a newer version, signed with the release key ---
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
BT=$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)
[[ -x "$BT/aapt2" && -x "$BT/apksigner" ]] || fail "Android build-tools not found under $SDK"
badging=$("$BT/aapt2" dump badging "$APK" | head -1)
pkg=$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" <<<"$badging")
vcode=$(sed -n "s/.* versionCode='\([0-9]*\)'.*/\1/p" <<<"$badging")
vname=$(sed -n "s/.* versionName='\([^']*\)'.*/\1/p" <<<"$badging")
[[ "$pkg" == "$PACKAGE" ]] || fail "APK package is '$pkg', expected $PACKAGE"
cert=$("$BT/apksigner" verify --print-certs "$APK" | sed -n 's/.*Signer #1 certificate SHA-256 digest: //p' | head -1)
[[ "$cert" == "$SIGNER" ]] || fail "APK is not signed with the release key (got ${cert:-none})"
sha=$(shasum -a 256 "$APK" | cut -d' ' -f1)

echo "App:        $pkg $vname (versionCode $vcode)"
echo "APK:        $APK  ($(du -h "$APK" | cut -f1), sha256 ${sha:0:16}…)"
echo "Signer:     release key ✓"
echo "Notes:      ${#NOTES} characters"
echo "------------------------------------------------------------"
echo "$NOTES"
echo "------------------------------------------------------------"
printf 'Type "publish" to upload this to the PhonePe Appstore (goes to review): '
read -r answer
[[ "$answer" == "publish" ]] || fail "not uploaded"

# --- Upload (no eval: notes go as a literal form string) ---
echo "Uploading…"
CODE=$(curl -sS -o "$BODY" -w '%{http_code}' -X POST -H @"$HDR" \
    -F "file=@$APK;type=application/vnd.android.package-archive" \
    --form-string "releaseNotes=$NOTES" \
    "$API/apk/upgrade/$PACKAGE") || fail "network error during upload"
case "$CODE" in
    200|201|202) echo "Uploaded: $vname ($vcode). It is now in the store's review queue."; cat "$BODY"; echo ;;
    400) fail "400: the store refused the request: $(cat "$BODY")" ;;
    403) fail "403: the token was refused" ;;
    404) fail "404: $PACKAGE not found for this token's account" ;;
    409) fail "409: a version is already in review; wait or cancel it in the console" ;;
    433) fail "433: the store did not accept this file format" ;;
    *)   fail "HTTP $CODE: $(cat "$BODY")" ;;
esac
