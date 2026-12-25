# Talkies

An offline video and music player for Android 11 and later.

## Build

    ./gradlew testReleaseUnitTest assembleRelease

The APKs land in `app/build/outputs/apk/release/`. Most phones need the `arm64-v8a` one.

Keep `talkies.keystore` private and backed up. An APK signed with another key won't install
over this one, and uninstalling Talkies deletes the files in its private folder.

## Network use

The app opens no web addresses. `INTERNET` permission is there only to send video to a TV
on the same Wi-Fi.

## Licence note

Playback uses [libVLC](https://code.videolan.org/videolan/vlc-android) (LGPL 2.1 or later).
