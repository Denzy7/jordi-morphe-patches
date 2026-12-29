# Flightradar24 11.18.0 compatibility notes

This document records what changed for **11.18.0** (`versionCode 111800000`). The repository
pins one version at a time and now targets 11.18.0. The re-derivation procedure, the
`UserFeatures` field map and the reasoning behind the patches are still in
[`flightradar-11.16.1.md`](flightradar-11.16.1.md).

## Class mapping (11.16.1 → 11.18.0)

All obfuscated names are R8 output and change on every release.

| Purpose | 11.16.1 | 11.18.0 |
|---|---|---|
| Account wrapper (`User`) | `Le2j;` | `Lpej;` |
| Account data (`UserData`) | `Ln3j;` | `Lxfj;` |
| Feature flags (`UserFeatures`) | `Lu3j;` | `Legj;` |
| Feature strings (`UserFeaturesResponse`) | `Lv3j;` | `Lfgj;` |
| Tier mapper | `Lm3j;` | `Lwfj;` |
| User facade (interface) | `Ll3j;` (`Lk3j;`) | `Lvfj;` (`Lufj;`) |
| Tier enum | `Lhhh;` | `Lpsh;` |

The facade method names (`M`, `k`, `x`, `c`, `w`, `J`) and the `UserFeatures` fields `a` to `E`
are unchanged. The field map was checked against the generated `toString`.

## Changes

* **The tier enum shifted by one field.** `h` was Business in 11.16.1; in 11.18.0 `h` is Gold and
  Business is `i`. The hard-coded name still resolved, so the patch applied cleanly and
  returned the wrong tier. The patch now finds the constant through the `"BUSINESS"` name in
  the enum's `<clinit>`.
* **Bookmarks moved and lost their path strings.** The models moved from
  `com.flightradar24free.entity` to `com.flightradar24free.feature.bookmarks`, and the
  `/bookmarks` paths became a configured base URL plus a suffix. The fingerprints now use the
  class name suffix and the token message, and the patch writes the resolved response class
  into the extension.
* **The bookmarks tab checks the login twice.** `Lzm2;.z0` resolves the tab state and
  `Llm2$b;.a` fills the four lists. Both must be patched. The second reads only the Silver and
  Gold limits.

## Logged-out gates

These checks test for a missing account before they look at the tier or the feature flags, so
the tier patches alone do not cover logged-out users:

* **Adverts:** `Lvfj;.G()Z` returns true when nobody is logged in or `isAdvertsEnabled` is set. It
  is patched to return false.
* **Upgrade button:** the login observer `Lnkb;.a` shows "Unlock 60+ features" whenever nobody is
  logged in, and only consults `J()` otherwise. The logged-out branch is removed.

## Airport live streams

The airport panel is Jetpack Compose, so there is no layout to edit. Its photos are drawn by
`Lph9;.c` (`ImageCarousel.kt`), which receives only the image list:

* `Lrh0;.x0` gets the airport and the server response together, so the extension remembers which
  image URLs belong to an airport with a stream.
* `Lph9;.c` then calls Compose's `AndroidView` (`Ll81;.a`) with `Fr24StreamView` for those images
  and returns. The patch adds the app's renamed `Function1` interface to `Fr24StreamBridge`.
* Every airport pin on the live map is made by `Lmrb;.a` (`MapHelper.kt`), which gets the
  airport id. The badge is drawn onto the app's own pin image just before the marker is added.
  The `Lfy;` (`AirportData.kt`) constructor supplies the id, codes, name and country.
* Playback swaps pin images itself (`Lnq8;.a`, `Ltq8;.y1`), so a pin tapped there is expected to
  lose its badge.
* The player page uses the package name as its base URL, so that YouTube receives a referrer.

Tested on the device below at Lanzarote: playing, photo swiping, fullscreen and Back, popping
out, dragging, resizing and closing, pausing on leaving the app, opening the YouTube app, and
the badge on the normal and the selected pin. Without
the audio and camera patches, Nairobi, which has no stream, keeps the original carousel. The tabs were also checked at the other six
airports, the floating window at SXM, LGA, MSY and RNO, and rotation at MSY. Not tested: tablets,
the smallest pins, Playback, rotating with the window near a screen edge, and downloading the
stream list, which is not published yet.

## Airport audio

The patch only makes `Fr24AirportAudio.isEnabled()` return true; the button belongs to the tab bar
of the live streams patch, which then replaces the carousel of every airport with photos.

* The app's network security config allows cleartext only to `127.0.0.1`. `Fr24LocalProxy` relays
  `http` streams through there, so the config stays unchanged. Absolute `http` addresses inside an
  HLS playlist are not relayed.
* `MediaPlayer` buffers too much of a 16 kbps stream when given its URL (37 seconds in one test), so
  `Fr24LiveSource` feeds it the bytes as they arrive (6 seconds for the same stream). HLS still
  uses the URL.
* `Fr24SavedList` keeps the named streams of each airport as JSON in the app's preferences, and reads
  the single bare address that the first version saved.
* `Fr24AudioService` is a `mediaPlayback` foreground service, which the patch adds to the manifest
  with its permission. Its media session provides the player controls and headset buttons.

Tested on the device below: adding, renaming, switching and deleting saved streams, MP3 at 16 and
32 kbps and HLS from a local server through the relay, an
MP3 stream over `https`, a missing address, closing the panel, leaving the app, and starting a live
video while the audio plays. Not tested: AAC without HLS and a receiver on the home network.

In the background: leaving the app, 20 seconds with the screen off, reconnecting after the server
closed the stream, the headset pause button, and the player card, also on the lock screen. Not
tested: phone calls, unplugging headphones, swiping the app away and long periods with the screen
off.

## Custom airport cameras and backup

`Fr24Cameras` keeps its lists like the audio streams, and `videoOf` prefers the user's choice over
the published list. `Fr24ListDialog` draws the dialogs of both. `Fr24Backup` opens the system file
picker through a fragment of its own, so the app's activity needs no change.

Tested on the device below: refusing a channel link, adding, playing, switching and deleting a
camera at an airport with and one without a published stream, the pin badge, saving a backup,
restoring it twice, and refusing another file. Restoring bookmarks was tested on a PC only.

## Open data fallback

`fetchAdsb` asks opendata.adsb.fi when the first network fails or does not know the aircraft.
Before, an empty answer from the first network ended the search. Tested on a PC against two fake
networks.

## Verification performed

On 2026-12-29 the patch sources were compiled with `kotlinc` against the patcher bundled in
Morphe Desktop 2.8.0 and the classes were swapped into the `patches-1.0.1.mpp` bundle, reusing
its unchanged extension. `./gradlew buildAndroid` was **not** run. All four patches applied to
11.18.0 with `--validate`.

Tested on an armeabi-v7a device running Android 13, logged out:

* the map renders with a custom `mapsApiKey`, and aircraft and the flight panel load;
* no advert requests were logged and the upgrade button is hidden;
* an aircraft bookmark can be added and survives an app restart.

The splits used here came from Google Play for an Android 13 device and declare `minSdkVersion`
32, so Morphe reports that the target declares no `minSdk`. Play generates splits per Android
version, and store listings give Android 10 as the minimum, so `minSdk` is left unset.

Not tested: arm64 and x86 devices, a logged-in account, flight, airport and location bookmarks,
sorting and deleting bookmarks, the panel star, and the weather radar layer.
