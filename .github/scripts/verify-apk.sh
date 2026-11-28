#!/usr/bin/env bash
# Usage: verify-apk.sh APK VERSION_CODE COMMIT
# Checks the sole signer against release/signing-cert.sha256, plus alignment,
# package identity and version. Needs no secrets.
set -euo pipefail

fail() { echo "::error::$*" >&2; exit 1; }

[[ $# -eq 3 ]] || fail "Usage: verify-apk.sh APK VERSION_CODE COMMIT"
apk=$1 version_code=$2 commit=$3
build_tools=${ANDROID_HOME:?}/build-tools/35.0.0
root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)

expected=$(tr -d ':[:space:]' <"$root/release/signing-cert.sha256" | tr 'A-F' 'a-f')
[[ $expected =~ ^[0-9a-f]{64}$ ]] || fail "release/signing-cert.sha256 is not a SHA-256 fingerprint"

certificates=$("$build_tools/apksigner" verify --verbose --print-certs "$apk") ||
  fail "APK signature verification failed"
printf '%s\n' "$certificates"
signers=$(sed -nE 's/^Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-f]{64})$/\1/p' <<<"$certificates")
[[ $signers == "$expected" ]] || fail "APK signer does not match release/signing-cert.sha256"

"$build_tools/zipalign" -c 4 "$apk" || fail "APK is not zip-aligned"

badging=$("$build_tools/aapt2" dump badging "$apk")
package=${badging%%$'\n'*}
[[ $package == "package: name='net.yanmaani.snatchlock' versionCode='$version_code' versionName='"*"+g$commit' "* ]] ||
  fail "Unexpected package or version: $package"
if grep -q '^application-debuggable' <<<"$badging"; then
  fail "APK is debuggable"
fi
echo "Verified $apk"
