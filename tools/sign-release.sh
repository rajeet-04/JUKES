#!/usr/bin/env bash
# Signs an APK with the JUKES release key and the key-rotation lineage.
#
# The app shipped through 3.3.1 signed with the Android debug key. From 3.3.2 on the
# release key is the signer and the debug key is its ancestor in a lineage, so phones that
# have the old build update in place and keep their data. Phones below API 28 cannot read
# a lineage; they see the v1/v2 signature, which is still made with the old key.
#
# usage: tools/sign-release.sh <in.apk> [out.apk]      (default out: <in>-signed.apk)
#
# Secrets live outside the repo, in ~/.config/jukes (override with JUKES_KEYS):
#   release-signing.env (KS = path of the release keystore, ALIAS, PASS, optional KEYPASS), lineage, and the old debug key at
#   ~/.android/debug.keystore (alias androiddebugkey, password android).
set -euo pipefail

in="${1:?usage: tools/sign-release.sh <in.apk> [out.apk]}"
out="${2:-${in%.apk}-signed.apk}"
keys="${JUKES_KEYS:-$HOME/.config/jukes}"
bt="${ANDROID_HOME:-$HOME/Library/Android/sdk}/build-tools"
apksigner="$(ls -d "$bt"/*/ | sort -V | tail -1)apksigner"

# shellcheck disable=SC1091
source "$keys/release-signing.env"
old_ks="${OLD_KS:-$HOME/.android/debug.keystore}"

"$apksigner" sign --min-sdk-version 26 --lineage "$keys/lineage" \
  --ks "$old_ks" --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android \
  --next-signer \
  --ks "$KS" --ks-key-alias "$ALIAS" --ks-pass "pass:$PASS" --key-pass "pass:${KEYPASS:-$PASS}" \
  --out "$out" "$in" 2>&1 | grep -v "WARNING"

"$apksigner" verify --print-certs -v "$out" 2>&1 | grep -v "WARNING" | grep -i "verifies\|Verified using\|certificate SHA-256\|DOES NOT"
echo "signed: $out"
