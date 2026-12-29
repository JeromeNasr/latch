# Latch

A private caller ID, call blocker and scam-text checker for Android 10 and newer. Free, no ads, no account, and no internet permission.

## Build

Needs JDK 17+ and the Android SDK (platform 36).

    gradle :engine:test :app:testCallsDebugUnitTest :app:testFullDebugUnitTest
    gradle :app:assembleRelease

This makes two versions of the same app:

- `calls`: caller ID and call blocking, with no access to texts. Google Play Protect can refuse apps from outside the Play Store that ask to read texts, so this is the one to try first.
- `full`: the same, plus text sorting and scam-text warnings.

They share one app ID and signing key, so either can be installed over the other.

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
