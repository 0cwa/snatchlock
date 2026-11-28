#!/usr/bin/env bash
# Usage: sign-apk.sh UNSIGNED_APK SIGNED_APK
# Reads the signing bundle from SNATCHLOCK_ANDROID_SIGNING (see RELEASING.md).
# Never enable shell tracing here.
set +x
set -euo pipefail
export LC_ALL=C
umask 077

fail() { echo "::error::$*" >&2; exit 1; }

bundle=${SNATCHLOCK_ANDROID_SIGNING-}
unset SNATCHLOCK_ANDROID_SIGNING # keep it away from child processes
[[ $# -eq 2 ]] || fail "Usage: sign-apk.sh UNSIGNED_APK SIGNED_APK"
[[ -n $bundle ]] || fail "Actions secret SNATCHLOCK_ANDROID_SIGNING is not set"
build_tools=${ANDROID_HOME:?}/build-tools/35.0.0

# jq errors can quote their input, so its stderr is discarded.
printf '%s' "$bundle" | jq -es '
    length == 1 and (.[0] | type == "object"
      and keys == ["keyAlias", "keystoreBase64", "password"]
      and all(.[]; type == "string"))' >/dev/null 2>&1 ||
  fail "Signing secret must be a JSON object with string keys keyAlias, keystoreBase64 and password"
field() { printf '%s' "$bundle" | jq -j ".$1" 2>/dev/null; }
password=$(field password)
keystore=$(field keystoreBase64)
key_alias=$(field keyAlias)
unset bundle

# GitHub masks only the whole secret, so mask each extracted value too.
mask() {
  [[ ${GITHUB_ACTIONS-} == true && -n $1 ]] || return 0
  local value=${1//'%'/'%25'}
  value=${value//$'\r'/'%0D'}
  value=${value//$'\n'/'%0A'}
  printf '::add-mask::%s\n' "$value"
}
mask "$password"
mask "$keystore"

[[ $key_alias == snatchlock ]] || fail "Signing key alias must be snatchlock"
[[ $password =~ ^[!-~]{16,}$ ]] ||
  fail "Signing password must be at least 16 printable ASCII characters without spaces"
[[ $keystore =~ ^[A-Za-z0-9+/]+={0,2}$ ]] || fail "keystoreBase64 must be single-line base64"

keystore_file=$(mktemp "${RUNNER_TEMP:?}/snatchlock-keystore.XXXXXX")
trap 'rm -f "$keystore_file"' EXIT
printf '%s' "$keystore" | base64 --decode >"$keystore_file" || fail "keystoreBase64 does not decode"
unset keystore

SIGNING_PASSWORD=$password "$build_tools/apksigner" sign \
  --ks "$keystore_file" --ks-type PKCS12 --ks-key-alias snatchlock \
  --ks-pass env:SIGNING_PASSWORD --key-pass env:SIGNING_PASSWORD \
  --v4-signing-enabled false --out "$2" "$1"
