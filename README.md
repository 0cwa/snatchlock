# SnatchLock

*it won't open, because it's a security phone*

SnatchLock is a clean-room reimplementation of Google's Theft Detection Lock.
When the screen is on, it watches the accelerometer for movement. If there's a
sudden movement, it runs a classifier model on the period of time before and
after, and locks it depending on the verdict.

The Models screen includes the original Box and Tree classifiers. The original
SnatchLock author reports that they verified the process used to produce these
models was lawful. See [NOTICE.md](NOTICE.md) for model provenance. The default
baseline is an experimental motion rule that has not been validated for theft detection.

- Does not require a Google account or Google Play Services.
- No Internet permission.
- Locks via device admin, lacking the ability to do anything else.
- Custom models are supported.

## Credits

The idea isn't novel; Google were beaten to the punch by wesaphzt, whose project
Private Lock was inspired by PluckLockEx, which in turns was based on
PluckLock.

Some manifest files were copied from Private Lock to get the Device Admin to work.

## License

GPLv3. See [LICENSE](LICENSE) and [NOTICE.md](NOTICE.md).

## Release verification

Local `assembleRelease` can produce an unsigned APK. For publication, configure
`keystore.properties` outside version control and run
`./gradlew :app:verifyReleaseForPublication -PreleaseCertificateSha256=<trusted SHA-256>`.
The fingerprint must come from an independently trusted release certificate;
the verification task requires a signed APK and checks its sole signer. Verify
update compatibility on a device before release. The wrapper pins Gradle and its distribution checksum. Dependency checksums
were bootstrapped from resolved artifacts and need independent review; they do
not establish artifact provenance or reproducible builds.

Pushes to `security-hardening` publish signed APKs automatically; see
[RELEASING.md](RELEASING.md).
