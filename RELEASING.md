# Automatic releases

Every push to `security-hardening`, including a merged pull request, runs
[the release workflow](.github/workflows/release.yml). It publishes a GitHub
release holding a signed APK and its SHA-256 file. Pull requests do not trigger
it. These builds are not tested on a device.

| Job | Does | Token | Signing secret |
| --- | --- | --- | --- |
| Test and build | `:core:test`, release lint, unsigned APK | read | no |
| Sign and verify | `apksigner`, then signer, alignment and version checks | read | yes, one step |
| Publish release | checks the APK again, creates the release | write | no |

## Versions

- Version code: the number of commits reachable from the released commit
  (`git rev-list --count`). It rises with every fast-forward push.
- Version name: `1.0+g<12-character commit>`.
- Tag: `build-<version code>-<12-character commit>`.

Local builds keep version code 1 and version name `1.0`. Android will not
install one over a release, and a differently signed install must be removed
first (deactivate its device admin, which also loses its settings).

Do not rewrite the history of the default branch: version codes could repeat or
go down. Publishing fails if an equal or higher version code belongs to a commit
that does not descend from the one being released. To recover, add commits until
the count exceeds the highest released version code.

## Signing

The Actions secret `SNATCHLOCK_ANDROID_SIGNING` in the `android-release-signing`
environment is one JSON object:

```json
{"keystoreBase64": "<single-line base64 PKCS12>", "keyAlias": "snatchlock", "password": "<store and key password>"}
```

The password is at least 16 printable ASCII characters without spaces.
[release/signing-cert.sha256](release/signing-cert.sha256) is the public
certificate fingerprint; a release signed by any other key fails. Android only
accepts updates signed with the same key, so keep a backup of it.

Configure `android-release-signing` to allow deployments only from the
`security-hardening` branch. Leave manual approval disabled for automatic
releases. Keep the secret in that environment so the branch policy applies.

## Reruns and overlapping pushes

- Use **Re-run failed jobs** after fixing a missing secret or a transient error.
  The unsigned APK is kept for 7 days; after that, re-run all jobs.
- A published release is never replaced. An interrupted draft for the same tag
  is deleted and recreated.
- Publishing runs one at a time. If an older commit finishes after a newer one,
  it is published without taking the "Latest" mark.
- GitHub keeps at most 100 publish jobs waiting.
- A run takes the workflow and scripts from its own commit, so fixing them needs
  a new push.
