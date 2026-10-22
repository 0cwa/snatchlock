# SnatchLock

*it won't open, because it's a security phone*

SnatchLock is a clean-room reimplementation of Google's Theft Detection Lock.
When the screen is on, it watches the accelerometer for movement. If there's a
sudden movement, it runs a classifier model on the period of time before and
after, and locks it depending on the verdict.

Reverse-engineered classifier models from Google Play Services are included.

- Does not require a Google account or Google Play Services.
- No Internet permission.
- Locks via device admin, lacking the ability to do anything else.
- Custom models are supported.

## Credits

The idea isn't novel; Google were beaten to the punch by wezapht, whose project
Private Lock was inspired by PluckLockEx, which in turns was based on
PluckLock.

Some manifest files were copied from Private Lock to get the Device Admin to work.

## License

GPLv3.
