#!/usr/bin/env bash
# ScooterSim APK pipeline (test tool, not part of Ruta): Ruta's pure root Kotlin files + src/*.kt +
# kotlin-stdlib -> one dex; the manifest via aapt2 (no resources); zipalign; sign with a local DEBUG
# key. No Gradle. Mirrors Ruta's build.sh.
#
#   bash tools/scootersim/build.sh                 full build -> tools/scootersim/build/scootersim.apk
#   bash tools/scootersim/build.sh --compile-only  kotlinc only
#   bash tools/scootersim/build.sh --test          host tests (tests/*Test.kt) on the JVM, no Android
#
# Ruta's files: every root *.kt that is pure (no android./androidx. reference, same rule as Ruta's
# test.sh) is compiled in, so the sim reuses SimIqube (the clean-room iQube model from
# docs/protocols/tvs-iqube.md) and SimRide. Ruta's own sources and build are not touched.
#
# Signing: a debug keystore is generated on first use at tools/scootersim/build/debug.keystore with a
# random password in build/debug.pass (both git-ignored, never committed; delete build/ to make new
# ones). Environment as in Ruta's build.sh: ANDROID_HOME, ANDROID_BUILD_TOOLS [36.0.0],
# ANDROID_PLATFORM [android-36], KOTLIN_LIB.
set -euo pipefail

SIM="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
RUTA="$(cd -- "$SIM/../.." && pwd)"
fail() { echo "scootersim/build.sh: $*" >&2; exit 1; }

VERSION_CODE=1
VERSION_NAME=0.1
MIN_SDK=31          # BLUETOOTH_ADVERTISE / BLUETOOTH_CONNECT runtime permissions
TARGET_SDK=36

BUILD="$SIM/build"
OUTPUT="$BUILD/scootersim.apk"

mode=full
case "${1:-}" in
    "") ;;
    --compile-only) mode=compile ;;
    --test) mode=test ;;
    -h|--help) sed -n '2,19p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) fail "unknown flag '$1' (use --compile-only, --test or none)" ;;
esac

# ---------------------------------------------------------------- toolchain
default_sdk() {
    for dir in "$HOME/Library/Android/sdk" "$HOME/Android/Sdk"; do [[ -d "$dir" ]] && { echo "$dir"; return; }; done
    echo "$HOME/Library/Android/sdk"
}
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-${ANDROID_SDK:-$(default_sdk)}}}"
BT="$SDK/build-tools/${ANDROID_BUILD_TOOLS:-36.0.0}"
ANDROID_JAR="$SDK/platforms/${ANDROID_PLATFORM:-android-36}/android.jar"

command -v kotlinc >/dev/null || fail "kotlinc not on PATH"
command -v java >/dev/null || fail "java not on PATH"
if [[ -z "${KOTLIN_LIB:-}" ]]; then
    kotlinc_real="$(python3 -c 'import os,sys; print(os.path.realpath(sys.argv[1]))' "$(command -v kotlinc)" 2>/dev/null || command -v kotlinc)"
    kotlin_home="$(dirname -- "$(dirname -- "$kotlinc_real")")"
    for dir in "$kotlin_home/lib" "$kotlin_home/libexec/lib" /opt/homebrew/opt/kotlin/libexec/lib /usr/local/opt/kotlin/libexec/lib; do
        [[ -e "$dir/kotlin-stdlib.jar" ]] && { KOTLIN_LIB="$dir"; break; }
    done
fi
[[ -n "${KOTLIN_LIB:-}" ]] || fail "kotlin-stdlib.jar not found next to kotlinc (set KOTLIN_LIB)"
STDLIB="$KOTLIN_LIB/kotlin-stdlib.jar"

# Pure = no code line mentions an android./androidx. name (comment lines ignored); as Ruta's test.sh.
is_pure() {
    awk '/^[[:space:]]*(\/\/|\*|\/\*)/ { next }
         /(^|[^[:alnum:]_.])androidx?\./ { found = 1; exit }
         END { exit found }' "$1"
}
ruta_pure=()
for file in "$RUTA"/*.kt; do is_pure "$file" && ruta_pure+=("$file"); done
sim_sources=("$SIM"/src/*.kt)
sim_pure=()
for file in "${sim_sources[@]}"; do is_pure "$file" && sim_pure+=("$file"); done

stage=setup
trap 'echo "scootersim/build.sh: FAILED during: $stage" >&2' ERR
mkdir -p "$BUILD"

# ---------------------------------------------------------------- host tests
if [[ $mode == test ]]; then
    failed=()
    for test in "$SIM"/tests/*Test.kt; do
        name="$(basename "$test" .kt)"
        stage="test $name"
        echo "== $name"
        kotlinc "${ruta_pure[@]}" "${sim_pure[@]}" "$test" -nowarn -include-runtime -d "$BUILD/$name.jar" 2>&1 | grep -v '^warning' || true
        [[ -e "$BUILD/$name.jar" ]] || { failed+=("$name (compile)"); continue; }
        main="$(unzip -p "$BUILD/$name.jar" META-INF/MANIFEST.MF | tr -d '\r' | sed -n 's/^Main-Class: //p')"
        if java -ea -cp "$BUILD/$name.jar" "${main:-dev.codesurgen.ruta.scootersim.${name}Kt}"; then echo "PASS $name"; else failed+=("$name"); fi
        rm -f "$BUILD/$name.jar"
    done
    (( ${#failed[@]} == 0 )) || { printf 'FAILED: %s\n' "${failed[@]}" >&2; exit 1; }
    echo "All scootersim tests passed."
    exit 0
fi

[[ -e "$ANDROID_JAR" ]] || fail "missing $ANDROID_JAR (set ANDROID_PLATFORM)"
[[ -x "$BT/aapt2" ]] || fail "missing $BT (set ANDROID_BUILD_TOOLS)"

# 1. Kotlin -> JVM bytecode, against android.jar only (as Ruta).
stage=kotlinc
rm -f "$BUILD/classes.jar"
kotlinc "${ruta_pure[@]}" "${sim_sources[@]}" -jvm-target 1.8 -no-jdk -no-stdlib -no-reflect \
    -cp "$STDLIB:$ANDROID_JAR" -d "$BUILD/classes.jar"
if [[ $mode == compile ]]; then
    printf 'Compiled %d Ruta pure files + %d sim files -> %s\n' "${#ruta_pure[@]}" "${#sim_sources[@]}" "$BUILD/classes.jar"
    exit 0
fi

# 2. dex (d8 may warn about Kotlin metadata versions; only other diagnostics are shown).
stage=d8
rm -rf "$BUILD/dex" && mkdir -p "$BUILD/dex"
if ! "$BT/d8" --release --min-api "$MIN_SDK" --lib "$ANDROID_JAR" --output "$BUILD/dex" \
        "$BUILD/classes.jar" "$STDLIB" >"$BUILD/d8.log" 2>&1; then
    cat "$BUILD/d8.log" >&2
    false
fi
grep -vE '[Kk]otlin[ .][Mm]etadata|^[[:space:]]+at |: Should never be called$|^$' "$BUILD/d8.log" || true

# 3. Manifest -> base APK (no resources). Debuggable: this is a test tool.
stage=aapt2
rm -f "$BUILD/unsigned.apk"
"$BT/aapt2" link -o "$BUILD/unsigned.apk" -I "$ANDROID_JAR" --manifest "$SIM/AndroidManifest.xml" \
    --min-sdk-version "$MIN_SDK" --target-sdk-version "$TARGET_SDK" \
    --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" --replace-version --debug-mode

# 4. Add the dex files.
stage=package
(cd "$BUILD/dex" && zip -q -X -D "$BUILD/unsigned.apk" classes*.dex)

# 5. Align and sign with the local debug key.
stage=zipalign
"$BT/zipalign" -f -P 16 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

stage=debug-key
KEYSTORE="$BUILD/debug.keystore"
PASSFILE="$BUILD/debug.pass"
if [[ ! -f "$KEYSTORE" || ! -f "$PASSFILE" ]]; then
    rm -f "$KEYSTORE" "$PASSFILE"
    (umask 077; od -An -tx1 -N16 /dev/urandom | tr -d ' \n' >"$PASSFILE")
    SIM_KEY_PASS="$(cat "$PASSFILE")" keytool -genkeypair -keystore "$KEYSTORE" -storetype PKCS12 \
        -alias scootersim -keyalg RSA -keysize 2048 -validity 3650 \
        -dname "CN=ScooterSim debug, O=Ruta test tool" \
        -storepass:env SIM_KEY_PASS -keypass:env SIM_KEY_PASS >/dev/null 2>&1
    echo "Generated a debug key at $KEYSTORE (git-ignored)"
fi

stage=apksigner
rm -f "$OUTPUT"
SIM_KEY_PASS="$(cat "$PASSFILE")" "$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias scootersim \
    --ks-pass env:SIM_KEY_PASS --key-pass env:SIM_KEY_PASS \
    --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled false --v4-signing-enabled false \
    --alignment-preserved --out "$OUTPUT" "$BUILD/aligned.apk"
"$BT/apksigner" verify "$OUTPUT"
printf 'Built %s (%s KB)\n' "$OUTPUT" "$(( $(wc -c <"$OUTPUT") / 1024 ))"
