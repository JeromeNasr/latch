# Latch

A private caller ID, call blocker and scam-text checker for Android 10 and newer. Free, no ads, no account, and no internet permission.

## Build

Needs JDK 17+ and the Android SDK (platform 36).

    gradle :engine:test :app:testDebugUnitTest
    gradle :app:assembleRelease

The release build is signed when `keystore/latch.jks` and `keystore/signing.properties` exist. Keep both: Android only installs an update over an existing copy when it is signed with the same key.

## Layout

- `engine/`: plain Kotlin with no Android code. Number parsing, the blocking decision (`Decider.kt`), list import, text sorting, dial-pad search.
- `app/call/`: what runs when the phone rings. `ScreeningService` answers Android; any error or delay lets the call ring.
- `app/data/`: local storage and read-only access to contacts, calls and texts.
- `app/ui/`: the screens.

## Rules that must stay true

1. No INTERNET permission. A test and the manifest both enforce it.
2. When in doubt, the call rings.
3. A choice about one exact number beats every general rule.
