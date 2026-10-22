# SnatchLock

Locks your device when it is yanked rapidly.

While the screen is on, SnatchLock watches the accelerometer. A snatched
phone has a distinct motion signature: a violent spike followed by a couple
of seconds of sustained motion, measured against about two seconds of quiet
in-hand motion just before. On a detection the device locks immediately.
Drops, taps, and normal handling don't match.

**To test it:** hold the phone still for a few seconds, then make a sudden
movement (a quick yank). The device should lock.

## Setup

1. Grant notifications, device admin, battery-optimization exemption, and
   exact alarms (the app walks you through this on first launch).
2. Pick a model — the default (Tree, Google Play) is recommended.
3. Keep the app installed; the service restarts after reboots and swipe-away.

## Notes

- Force-stopping the app from Android settings disables protection until the
  next reboot or manual launch.
- Detection runs entirely on-device; the app has no internet permission.
- Custom models are Lua files (see SPEC-v1.1 §D); setting changes are live.

## Credits

Device-admin locking pattern follows the standard Android device-admin API
as also used by the GPLv3 app Privatelock (wesaphzt).
