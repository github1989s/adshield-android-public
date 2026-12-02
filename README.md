# AdShield

An ad blocker for Android 9 and newer, with a built-in ad-free browser and YouTube playlists.
Everything runs on the phone: no accounts, no servers, no tracking.

## Download

**[⬇ AdShield-v1.7.apk](releases/AdShield-v1.7.apk)** (Android 9 or newer)

1. Open the link on your phone and tap **Download** (the ⋯ menu → Download, or "View raw").
2. Open the downloaded file and tap **Install**. Allow "install unknown apps" if asked.
3. If Play Protect warns you, tap **More details → Install anyway** (it warns because the
   app is not from the Play Store).

Older versions stay in the [`releases/`](releases/) folder.

## Features

- **Blocks ads in all apps and browsers.** A local on-device "VPN" checks each website
  name against about 80,000 known ad and tracker domains
  ([StevenBlack hosts list](https://github.com/StevenBlack/hosts)). Only DNS lookups go
  through it; your other traffic is untouched.
- **Ad-free browser.** Blocks ad servers on every site and removes YouTube video ads.
- **Background play.** Videos keep playing with the screen off until you close the app.
  The lock screen shows the video name, picture and ⏮ ⏯ ⏭ controls. YouTube's
  "Video paused. Continue watching?" popup is answered automatically.
- **Autoplay control.** Next video plays automatically (can be switched off).
- **My Playlists.** Save YouTube videos into playlists without signing in; play all or shuffle.
- **Share → AdShield** from the YouTube app to watch a video without ads.

## Limits

- Ads inside the official YouTube app can't be blocked (they come from the same servers as
  the videos). Use the AdShield browser instead.
- Netflix / Hotstar ad plans put ads inside the video stream itself, so they can't be removed.
- Private DNS must be **Off** in phone settings while AdShield is on.

## Build

Needs JDK 17+ and the Android SDK (platform 34, build-tools 34).

```bash
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew assembleRelease
```

The signed APK is written to `app/build/outputs/apk/release/app-release.apk`.

### Signing

The release signing key is **not** in this repository. To build an APK that installs over an
existing AdShield, put these two files in the `app/` folder (both are git-ignored):

- `adshield.keystore`
- `keystore.properties` with `storeFile`, `storePassword`, `keyAlias`, `keyPassword`

Without them the build still works but is signed with a debug key, so you must uninstall the
old app before installing it.

## Project layout

| Path | What it is |
|---|---|
| `app/src/main/java/com/adshield/app/AdBlockVpnService.java` | On-device DNS ad blocker (local VPN) |
| `app/src/main/java/com/adshield/app/BrowserActivity.java` | Ad-free browser, background play, playlist playback |
| `app/src/main/java/com/adshield/app/Playlist*.java` | My Playlists screens and storage |
| `app/src/main/assets/blocklist.txt` | Bundled ad/tracker domain list |
| `app/src/main/assets/*.js` | Scripts for YouTube ad removal, background play, autoplay |

## Privacy

AdShield has no servers and no analytics. It only connects to the internet to forward DNS
lookups (to your network's DNS, 1.1.1.1 or 8.8.8.8), to download the block list when you tap
"Update block list", and to fetch a video's title when you add one to a playlist by link.

## License

MIT
