# Latch

A private caller ID, call blocker and scam-text checker for Android 10 and newer. Free, no ads, no account, and no internet permission.

## Build

Needs JDK 17+ and the Android SDK (platform 36).

    gradle :engine:test :app:testLiteDebugUnitTest :app:testCallsDebugUnitTest :app:testFullDebugUnitTest
    gradle :app:assembleRelease

This makes three versions of the same app:

- `lite`: call blocking and caller ID through Android's call-screening role. Asks only for contacts and notifications. It shows the caller in a notification instead of a card, lists calls from the moment it is set up, checks messages you share or paste instead of reading your texts, and rings a fake call only while its screen stays open.
- `calls`: everything except the text features.
- `full`: everything, including text sorting and scam-text warnings.

Google Play Protect can refuse apps from outside the Play Store that ask for a lot, so try `lite` if the others won't install.

How `lite` manages without phone permissions: Android shows the call-screening app every incoming call, and outgoing ones too, and opens `CallEndedActivity` in it when a call ends (`TelecomManager.ACTION_POST_CALL`). That gives it a call list, missed calls, "Who was that?" and the pause after an emergency call. Phone makers can change this, so nothing essential depends on it.

They share one app ID and signing key, so any of them can be installed over another.

The release build is signed when `keystore/latch.jks` and `keystore/signing.properties` exist. Keep both: Android only installs an update over an existing copy when it is signed with the same key.

## Layout

- `engine/`: plain Kotlin with no Android code. Number parsing, the blocking decision (`Decider.kt`), list import, text sorting, dial-pad search.
- `app/call/`: what runs when the phone rings. `ScreeningService` answers Android; any error or delay lets the call ring.
- `app/data/`: local storage and read-only access to contacts, calls and texts.
- `app/ui/`: the screens.

## Staying fast

- Working out a phone number (country, validity, place) is by far the slowest thing the app does. `Numbers` remembers each answer, and `Kept` saves the ones for contacts and recent callers in the app's private cache, so a start doesn't repeat them.
- Anything done per row of a list takes a `Directory.Known`, which reads rules, names and settings once for the whole list.
- `ScreeningService` answers Android as soon as nothing left to check could change the answer. Writing history comes after.
- `app/src/main/baseline-prof.txt` tells Android which code to compile ahead of time. Add new packages there.

## Rules that must stay true

1. No INTERNET permission. A test and the manifest both enforce it.
2. When in doubt, the call rings.
3. A choice about one exact number beats every general rule.
