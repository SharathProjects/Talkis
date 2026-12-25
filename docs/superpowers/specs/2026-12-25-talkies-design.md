# Talkies: offline video player (approved 2026-12-25)

**Why:** MX Player's local features without ads, streaming, accounts or tracking.
"Talkies" is a working name. Name, icon and look are original.

## Goals
- Library: folders, search, sort, resume, "new" tags, playlists, music tab.
- Playback: HW, HW+, SW decoding; speed; audio tracks; background play; picture-in-picture.
- Gestures: swipe for seek, volume, brightness; pinch to zoom.
- Subtitles: embedded and external, styling, sync.
- Privacy: PIN-locked private folder, kids lock.
- Casting: Chromecast with subtitles and phone controls; conversion of formats the TV
  can't play; a shortcut to Android's own Cast screen for mirroring.

## Non-goals
Streaming, ads, accounts, analytics, online subtitle search, phone-to-phone sharing (later).

## Constraints
- Never contacts the internet. INTERNET permission is held only for casting over local Wi-Fi.
- The TV itself needs internet to start a Chromecast session. No companion TV app.
- Android 11+ (one storage and delete-permission model, so no legacy code paths).

## Approaches
1. **libVLC (chosen, builder's call):** plays nearly all formats, renders styled subtitles, and
   includes Chromecast sending with conversion. Cost: about 45 MB of native code per CPU type.
2. Media3 + FFmpeg decoders + Google Cast SDK: smaller, but no WMV, and the conversion
   for casting would have to be written by hand; needs Google Play Services.
3. libmpv: excellent playback, no casting at all.

Chromecast over a companion TV app was the user's pick.
