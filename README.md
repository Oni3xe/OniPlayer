# OniPlayer

An offline music player for Android with a cyberpunk HUD look.

OniPlayer is part of the **Oni suite**, a set of Android apps built on [ChromeKit](https://github.com/Oni3xe/ChromeKit), so it shares its look and themes with OniLauncher and the other Oni apps.

<p align="center"><img src="docs/screenshots/now-playing.webp" alt="OniPlayer Now Playing" width="260"> &nbsp; <img src="docs/screenshots/library.webp" alt="OniPlayer library" width="260"></p>

## Features

- **Your own files**: pick a music folder and it's scanned for FLAC, MP3, AAC/M4A, OGG/Opus and WAV. Rescan picks up new, removed and changed files, and a moved or renamed track keeps its playlists, play count and favorite.
- **Library** by artist, album, song or folder, with search, a queue you can reorder, shuffle and repeat. The queue and position survive restarts.
- **Now Playing** with album art, a live spectrum and a waveform seek bar. Tap the visualizer to switch between Spectrum, Glow, Waveform outline, Waveform bars, Horizontal bars or None.
- **10-band equalizer** with a draggable curve, built-in presets, and your own saved, renamed or deleted custom curves.
- **Playlists**: create, pin, reorder, set a cover image, and long-press to edit, rename, delete or add to another list. Smart lists for Most Played and Recently Added. Import M3U/M3U8, export M3U, M3U8 or JSON.
- **Tag editor** for title, artist, album, track, year, genre and artwork, written to the file. The original tags are backed up first so you can restore them.
- **Background playback** with notification and lock-screen controls. Pauses when headphones are unplugged.
- **Themes, glass and shadow** in Settings, or follow the theme of OniLauncher.

## Privacy

- No internet permission. No ads, analytics or crash reporting.
- Music is read only from the folder you pick. No broad storage permission.
- Microphone permission is optional and only feeds the live visualizer (Android's Visualizer API needs it to read the app's own audio). Nothing is recorded. Deny it and the visualizer runs on a simulated feed.

## Install

Download the latest APK from the [GitHub releases page](https://github.com/Oni3xe/OniPlayer/releases/latest). F-Droid and Play Store releases are planned.

Runs on Android 8.0+ (minSdk 26).

## Build

Requirements: JDK 21 and Android SDK platform 37.

```bash
git clone --recurse-submodules https://github.com/Oni3xe/OniPlayer.git
cd OniPlayer
./gradlew assembleDebug         # APK in app/build/outputs/apk/debug/ (id com.oni3xe.oniplayer.debug, "OniPlayer dev": installs next to the release)
./gradlew testDebugUnitTest     # unit and screenshot tests
./gradlew lintDebug             # lint
```

Already cloned without submodules? Run `git submodule update --init`.

### ChromeKit

[ChromeKit](https://github.com/Oni3xe/ChromeKit) is a git submodule at `chromekit/`, pinned to v1.6.0. It provides the design tokens, themes, fonts and shared HUD components. The token files listed in [`chromekit.json`](chromekit.json) are generated, so don't edit them by hand:

```bash
python3 chromekit/tools/gen_tokens.py --config chromekit.json --root .            # regenerate
python3 chromekit/tools/gen_tokens.py --config chromekit.json --root . --check    # verify
python3 chromekit/tools/check_standard.py --config chromekit.json --root .        # design rules
```

## Playlist JSON format

JSON exports use the `oniplayer.playlist/1` schema:

```json
{
  "schema": "oniplayer.playlist/1",
  "name": "Night drive",
  "exported": "2026-12-11T20:47:00Z",
  "count": 1,
  "artwork": { "<sha1 of the image>": { "mime": "image/jpeg", "base64": "..." } },
  "tracks": [
    { "title": "Track", "artist": "Artist", "album": "Album", "albumArtist": "Artist",
      "track": 1, "disc": 0, "durationMs": 211000, "path": "../Artist/Album/01.flac", "art": "<sha1>" }
  ]
}
```

`artwork` and `art` are only there when "embed cover" is on. `path` follows the chosen path mode.

## License

OniPlayer is free software under the [GNU General Public License v3.0](LICENSE).

The Rajdhani and JetBrains Mono fonts come with ChromeKit under the SIL Open Font License 1.1 (see `chromekit/fonts/`). Tags are read and written with [jaudiotagger](https://bitbucket.org/ijabz/jaudiotagger) (LGPL-2.1-or-later, used unmodified as a library). AndroidX, Media3 and Room are Apache-2.0.
