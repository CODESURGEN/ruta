#!/usr/bin/env bash
# Ruta APK pipeline: our Kotlin + kotlin-stdlib + kotlinx-coroutines-core -> one dex; res/ via
# aapt2; zipalign; sign. No Gradle, no AppCompat/androidx; nothing from any other app is packaged.
#
#   bash build.sh                   full build -> dist/ruta-<version>.apk, then tests/check_apk.py
#   bash build.sh --compile-only    kotlinc only (what the APK is built from)
#   bash build.sh --resources-only  aapt2 compile + link of res/ and the manifest only (no Kotlin)
#   bash build.sh --unsigned        full build without signing -> dist/ruta-<version>-unsigned.apk
#                                   (F-Droid signs its own builds; no key needed). The build is
#                                   reproducible: this APK equals the signed one minus its signature.
#
# Environment (optional unless noted; defaults in brackets):
#   ANDROID_HOME / ANDROID_SDK_ROOT / ANDROID_SDK   Android SDK [~/Library/Android/sdk or ~/Android/Sdk]
#   ANDROID_BUILD_TOOLS     build-tools version [36.0.0]
#   ANDROID_PLATFORM        platform to compile against [android-36]
#   KOTLIN_LIB              folder with kotlin-stdlib.jar and kotlinx-coroutines-core-jvm.jar
#                           [found next to kotlinc, e.g. /opt/homebrew/opt/kotlin/libexec/lib]
# Signing (full build only, not --unsigned; required, there is no fallback key):
#   RUTA_KEYSTORE           signing keystore (.jks / .keystore)
#   RUTA_KEY_ALIAS          key alias in it
#   RUTA_KEYSTORE_PASS      keystore password; RUTA_KEY_PASS key password [same as the keystore's]
#   RUTA_SIGNER_SHA256      expected signing-certificate SHA-256 checked by tests/check_apk.py
#                           [the Ruta release key; forks signing with their own key set this]
#
# Each RUTA_* value comes from the environment, else from ./local.env (git-ignored shell file,
# e.g. one line that sources a file kept outside the project). Never commit a keystore or passwords.
# Make your own key with
#   keytool -genkeypair -keystore ~/ruta-fork.jks -alias ruta -keyalg RSA -keysize 4096 -validity 10000
# build/ is a disposable cache.
set -euo pipefail

SRC="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
fail() { echo "build.sh: $*" >&2; exit 1; }
# Signing settings: RUTA_* from the environment win over ./local.env.
SIGNING_VARS=(RUTA_KEYSTORE RUTA_KEY_ALIAS RUTA_KEYSTORE_PASS RUTA_KEY_PASS RUTA_SIGNER_SHA256)
for _name in "${SIGNING_VARS[@]}"; do
    [[ -z "${!_name:-}" ]] || declare "_env_$_name=${!_name}"
done
if [[ -f "$SRC/local.env" ]]; then
    # shellcheck source=/dev/null
    source "$SRC/local.env"
fi
for _name in "${SIGNING_VARS[@]}"; do
    _saved="_env_$_name"
    [[ -z "${!_saved:-}" ]] || declare "$_name=${!_saved}"
    unset "$_saved"
done
unset _name _saved

# Single source of truth for the version and SDK levels; aapt2 injects them into the manifest.
VERSION_CODE=121
VERSION_NAME=1.1.0
MIN_SDK=30
TARGET_SDK=36

BUILD="$SRC/build"
OUTPUT="$SRC/dist/ruta-$VERSION_NAME.apk"
UNSIGNED_OUTPUT="$SRC/dist/ruta-$VERSION_NAME-unsigned.apk"

mode=full
case "${1:-}" in
    "") ;;
    --compile-only) mode=compile ;;
    --resources-only) mode=resources ;;
    --unsigned) mode=unsigned ;;
    -h|--help) sed -n '2,29p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) fail "unknown flag '$1' (use --compile-only, --resources-only, --unsigned or none)" ;;
esac

# ---------------------------------------------------------------- signing key (full build only)
if [[ $mode == full ]]; then
    no_key() {
        fail "no release signing key configured: $1.
Set RUTA_KEYSTORE, RUTA_KEY_ALIAS and RUTA_KEYSTORE_PASS (RUTA_KEY_PASS if it differs) in the
environment or in ./local.env (git-ignored). APKs are never signed with a debug key. Forks: make a
key with keytool (see 'bash build.sh --help') and set RUTA_SIGNER_SHA256 to its certificate SHA-256.
'bash build.sh --compile-only' and 'bash build.sh --unsigned' need no key."
    }
    [[ -n "${RUTA_KEYSTORE:-}" ]] || no_key "RUTA_KEYSTORE is unset"
    KEYSTORE="${RUTA_KEYSTORE/#\~/$HOME}"
    # A relative path that does not exist from the current folder is taken from the project folder.
    [[ "$KEYSTORE" == /* || -e "$KEYSTORE" ]] || KEYSTORE="$SRC/$KEYSTORE"
    [[ -f "$KEYSTORE" ]] || no_key "keystore $KEYSTORE not found"
    [[ -n "${RUTA_KEY_ALIAS:-}" ]] || no_key "RUTA_KEY_ALIAS is unset"
    [[ -n "${RUTA_KEYSTORE_PASS:-}" ]] || no_key "RUTA_KEYSTORE_PASS is unset"
fi

# ---------------------------------------------------------------- toolchain
default_sdk() {
    for dir in "$HOME/Library/Android/sdk" "$HOME/Android/Sdk" "/opt/android-sdk"; do [[ -d "$dir" ]] && { echo "$dir"; return; }; done
    echo "$HOME/Library/Android/sdk"
}
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-${ANDROID_SDK:-$(default_sdk)}}}"
BUILD_TOOLS_VERSION="${ANDROID_BUILD_TOOLS:-36.0.0}"
PLATFORM="${ANDROID_PLATFORM:-android-36}"
BT="$SDK/build-tools/$BUILD_TOOLS_VERSION"
ANDROID_JAR="$SDK/platforms/$PLATFORM/android.jar"
export ANDROID_HOME="$SDK" ANDROID_BUILD_TOOLS="$BUILD_TOOLS_VERSION"

[[ -d "$SDK" ]] || fail "Android SDK not found at $SDK (set ANDROID_HOME)"
[[ -e "$ANDROID_JAR" ]] || fail "missing $ANDROID_JAR"
[[ -x "$BT/aapt2" ]] || fail "missing $BT"

GRADLE="${GRADLE_BIN:-$(command -v gradle || echo /usr/share/gradle/bin/gradle)}"
[[ -x "$GRADLE" ]] || fail "gradle not found (set GRADLE_BIN)"

stage=setup
trap 'echo "build.sh: FAILED during: $stage" >&2' ERR
mkdir -p "$BUILD" "$SRC/dist"
[[ $mode != full ]] || rm -f "$OUTPUT"
[[ $mode != unsigned ]] || rm -f "$UNSIGNED_OUTPUT"

if [[ $mode == resources ]]; then
    stage=aapt2
    "$GRADLE" processReleaseResources --no-daemon
    exit 0
fi

if [[ $mode == compile ]]; then
    stage=kotlinc
    "$GRADLE" compileReleaseKotlin --no-daemon
    exit 0
fi

stage=lint
python3 "$SRC/tests/check_icons.py" "$SRC"

GRADLE_BUILD="${TMPDIR:-/tmp}/ruta-gradle-build"
stage=gradle
if [[ $mode == unsigned ]]; then
    unset RUTA_KEYSTORE RUTA_KEY_ALIAS RUTA_KEYSTORE_PASS RUTA_KEY_PASS
    "$GRADLE" assembleRelease --no-daemon
    RAW_APK="$GRADLE_BUILD/outputs/apk/release/ruta-release-unsigned.apk"
    [[ -f "$RAW_APK" ]] || RAW_APK="$(find "$GRADLE_BUILD/outputs/apk/release" -name "*.apk" | head -n 1)"
    "$BT/zipalign" -f -P 16 4 "$RAW_APK" "$BUILD/aligned.apk"
    stage=check_apk
    python3 "$SRC/tests/check_apk.py" --unsigned "$BUILD/aligned.apk"
    stage=publish
    mv -f "$BUILD/aligned.apk" "$UNSIGNED_OUTPUT"
    printf 'Built %s (%s KB, unsigned)\n' "$UNSIGNED_OUTPUT" "$(( $(wc -c <"$UNSIGNED_OUTPUT") / 1024 ))"
    exit 0
fi

export RUTA_KEYSTORE="$KEYSTORE" RUTA_KEY_ALIAS RUTA_KEYSTORE_PASS
export RUTA_KEY_PASS="${RUTA_KEY_PASS:-$RUTA_KEYSTORE_PASS}"
"$GRADLE" assembleRelease --no-daemon
RAW_APK="$GRADLE_BUILD/outputs/apk/release/ruta-release.apk"
[[ -f "$RAW_APK" ]] || RAW_APK="$(find "$GRADLE_BUILD/outputs/apk/release" -name "*.apk" | head -n 1)"
"$BT/zipalign" -f -P 16 4 "$RAW_APK" "$BUILD/aligned.apk"

stage=apksigner
rm -f "$BUILD/signed.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$RUTA_KEY_ALIAS" \
    --ks-pass env:RUTA_KEYSTORE_PASS --key-pass env:RUTA_KEY_PASS \
    --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
    --v4-signing-enabled false --alignment-preserved \
    --out "$BUILD/signed.apk" "$BUILD/aligned.apk"
if [[ -n "${RUTA_SIGNER_SHA256:-}" ]]; then export RUTA_SIGNER_SHA256; else unset RUTA_SIGNER_SHA256; fi

stage=check_apk
python3 "$SRC/tests/check_apk.py" "$BUILD/signed.apk"
stage=publish
mv -f "$BUILD/signed.apk" "$OUTPUT"
printf 'Built %s (%s KB)\n' "$OUTPUT" "$(( $(wc -c <"$OUTPUT") / 1024 ))"
