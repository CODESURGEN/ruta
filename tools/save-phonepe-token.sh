#!/usr/bin/env bash
# Saves the PhonePe Appstore API token to ~/.ruta/phonepe.env (private, outside the repo) for
# tools/publish-phonepe.sh. Paste the token when asked; it is not shown or stored anywhere else.
set -euo pipefail
mkdir -p "$HOME/.ruta" && chmod 700 "$HOME/.ruta"
read -rs -p "Paste the PhonePe API token (with or without 'O-Bearer '): " T; echo
T="${T#Authorization: }"; T="${T#O-Bearer }"; T="$(printf '%s' "$T" | tr -d '[:space:]')"
[[ "$T" == eyJ* ]] || { echo "That doesn't look like the token (should start with eyJ). Nothing saved."; exit 1; }
umask 077
printf 'PHONEPE_API_TOKEN=%s\n' "$T" > "$HOME/.ruta/phonepe.env"
chmod 600 "$HOME/.ruta/phonepe.env"
unset T
echo "Saved to ~/.ruta/phonepe.env (private). Next: bash tools/publish-phonepe.sh --check"
