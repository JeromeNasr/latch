# Latch

A private caller ID, call blocker and scam-text checker for Android 10 and newer. Free, no ads, no account, and no internet permission.

## Build

Needs JDK 17+ and the Android SDK (platform 36).

    gradle :engine:test :app:testLiteDebugUnitTest :app:testCallsDebugUnitTest :app:testFullDebugUnitTest
    gradle :app:assembleRelease

This makes three versions of the same app:

- `lite`: call blocking and caller ID through Android's call-screening role. Asks only for contacts and notifications. It shows the caller in a notification instead of a card, and has no phone call history, spoken names or fake call. It can't pause blocking after an emergency call.
- `calls`: everything except the text features.
- `full`: everything, including text sorting and scam-text warnings.

Google Play Protect can refuse apps from outside the Play Store that ask for a lot, so try `lite` if the others won't install.

They share one app ID and signing key, so any of them can be installed over another.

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
