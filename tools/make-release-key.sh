#!/usr/bin/env bash
# Makes the key that signs this repository's releases (once) and prints what to put in GitHub's secrets.
# Keep the .keystore file somewhere safe: updates must always be signed with the same key.
#   bash tools/make-release-key.sh
set -euo pipefail
OUT="${1:-$HOME/freemytv-release.keystore}"
[ ! -e "$OUT" ] || { echo "$OUT already exists: keep it, don't make another one."; exit 1; }
read -r -s -p "Choose a password for the key (6+ characters): " PASS; echo
[ ${#PASS} -ge 6 ] || { echo "Too short."; exit 1; }
if command -v keytool >/dev/null 2>&1; then
  keytool -genkeypair -keystore "$OUT" -alias release -keyalg RSA -keysize 2048 -validity 36500 \
    -storepass "$PASS" -keypass "$PASS" -dname "CN=Free My TV release" >/dev/null
else
  # No Java here (Bazzite, Steam Deck...): openssl makes the same kind of key file (PKCS12).
  TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
  export PASS
  openssl req -x509 -newkey rsa:2048 -nodes -keyout "$TMP/k.pem" -out "$TMP/c.pem" -days 36500 \
    -subj "/CN=Free My TV release" 2>/dev/null
  openssl pkcs12 -export -inkey "$TMP/k.pem" -in "$TMP/c.pem" -name release -out "$OUT" -passout env:PASS
fi
echo "Key saved in $OUT (back it up)."
if command -v gh >/dev/null 2>&1 && gh auth status >/dev/null 2>&1; then
  base64 < "$OUT" | tr -d '\n' | gh secret set RELEASE_KEYSTORE_B64 --repo TOSanthony/free-my-tv
  printf '%s' "$PASS" | gh secret set RELEASE_KEYSTORE_PASS --repo TOSanthony/free-my-tv
  echo "Both secrets are set on GitHub."
else
  echo
  echo "On github.com/TOSanthony/free-my-tv > Settings > Secrets and variables > Actions > New repository secret:"
  echo "  RELEASE_KEYSTORE_PASS = the password you just typed"
  echo "  RELEASE_KEYSTORE_B64  = the text below (the whole line)"
  echo
  base64 < "$OUT" | tr -d '\n'; echo
fi
