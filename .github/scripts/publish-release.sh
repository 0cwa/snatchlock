#!/usr/bin/env bash
# Usage: publish-release.sh SIGNED_APK VERSION_CODE
# Needs GH_TOKEN, GITHUB_REPOSITORY and GITHUB_SHA. Safe to rerun: a published
# release is never changed. Callers must not run this concurrently.
set -euo pipefail

fail() { echo "::error::$*" >&2; exit 1; }

[[ $# -eq 2 ]] || fail "Usage: publish-release.sh SIGNED_APK VERSION_CODE"
apk=$1 version_code=$2
repo=${GITHUB_REPOSITORY:?} sha=${GITHUB_SHA:?}
tag=build-$version_code-${sha::12}
name=$(basename "$apk")
[[ $name == "snatchlock-$version_code-${sha::12}.apk" ]] || fail "Unexpected APK name: $name"
root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# One line per release: id, tag, draft flag, uploaded asset names.
gh api --paginate "repos/$repo/releases?per_page=100" --jq '.[] |
  [.id, .tag_name, .draft, ([.assets[] | select(.state == "uploaded") | .name] | join(","))] | @tsv' \
  >"$work/releases"

# Commit the tag points at, or nothing if there is no such tag.
tagged=$(gh api "repos/$repo/git/matching-refs/tags/$tag" \
  --jq ".[] | select(.ref == \"refs/tags/$tag\") | .object.sha")
[[ -z $tagged || $tagged == "$sha" ]] || fail "Tag $tag already points at $tagged"

drafts=() newest=0 newest_tag=
while IFS=$'\t' read -r id other draft assets; do
  if [[ $other == "$tag" ]]; then
    if [[ $draft == true ]]; then
      drafts+=("$id")
    else
      [[ $tagged == "$sha" && ",$assets," == *",$name,"* && ",$assets," == *",$name.sha256,"* ]] ||
        fail "Published release $tag is incomplete; inspect it by hand"
      echo "Release $tag is already published; leaving it unchanged"
      exit 0
    fi
  elif [[ $draft == false && $other =~ ^build-([0-9]+)-[0-9a-f]{12}$ ]] &&
    ((BASH_REMATCH[1] > newest)); then
    newest=${BASH_REMATCH[1]} newest_tag=$other
  fi
done <"$work/releases"

# An equal or higher version code is fine only if it came from a later commit
# (this run was overtaken). Anything else means the branch history was
# rewritten and the version code no longer increases.
latest=true
if ((newest >= version_code)); then
  relation=$(gh api "repos/$repo/compare/$sha...$newest_tag" --jq .status)
  [[ $relation == ahead ]] ||
    fail "$newest_tag does not descend from this commit (compare status: $relation); see RELEASING.md"
  latest=false
fi

# Leftovers from an interrupted earlier attempt at this same release.
for id in "${drafts[@]}"; do
  gh api --method DELETE "repos/$repo/releases/$id"
done

(cd "$(dirname "$apk")" && sha256sum "$name") >"$work/$name.sha256"
fingerprint=$(<"$root/release/signing-cert.sha256")
cat >"$work/notes.md" <<NOTES
Automatic build of commit $sha. It has not been tested on a device.

- Version code: $version_code
- APK SHA-256: $(cut -d' ' -f1 "$work/$name.sha256")
- Signing certificate SHA-256: $fingerprint
NOTES

# gh uploads the assets to a draft and publishes only once all have arrived.
gh release create "$tag" "$apk" "$work/$name.sha256" \
  --repo "$repo" --target "$sha" --latest="$latest" \
  --title "SnatchLock build $version_code (${sha::12})" --notes-file "$work/notes.md"
