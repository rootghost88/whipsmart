# Whipsmart

An Android player for the music files stored on your phone. It's built for one-handed use and for folding phones, with a retro player window and a pixel llama that bobs to the bass.

There are no accounts, no ads and no tracking. The only thing it ever goes online for is lyrics, and only if you ask.

<p>
  <img src="docs/screenshots/home.png" width="260" alt="Home: shuffle all, newest album, listening this week, playlists and recently played">
  <img src="docs/screenshots/now-playing.png" width="260" alt="Now Playing: large album cover, with the controls at the bottom within thumb reach">
  <img src="docs/screenshots/classic.png" width="260" alt="The Classic view: a retro player window with a green clock, spectrum and small buttons">
</p>

## What it does

### Playing music

- **Controls within thumb reach.** The mini-player swipes up into Now Playing, and the colors follow the album cover.
- **Crossfade** between songs, and **volume leveling** so quiet and loud songs match better.
- **10-band equalizer** with presets. It remembers a setting for each pair of headphones and for the speaker.
- **Sleep timer** and playback speed.
- **Play when headphones connect**, if you turn it on.
- Notification and lock screen controls, a home screen widget, and app icon shortcuts.
- "Play *album, artist or song* on Whipsmart" with Assistant or Gemini.

### Finding music

- Browse by playlist, album, artist, genre, song or folder, with an A-Z strip for long lists.
- Playlists that fill themselves: favorites, most played, recently played, recently added and never played.
- Import and export M3U playlists.
- Hide folders, and skip short clips such as voice notes.

<p>
  <img src="docs/screenshots/library.png" width="260" alt="Library: a grid of album covers">
  <img src="docs/screenshots/playlist.png" width="260" alt="A playlist with Play and Shuffle buttons">
  <img src="docs/screenshots/equalizer.png" width="260" alt="Equalizer: ten sliders with the Loudness preset on">
</p>

### Extras

- **Lyrics** from the song file, your own `.lrc` file or [LRCLIB](https://lrclib.net). Timed lyrics follow along.
- **Four Now Playing views:** album cover, spectrum, Classic and Visuals. Tap the picture to switch.
- **Classic skins.** Load your own `.wsz` skins into the Classic view. None are included.
- **Listening stats:** time per day, top songs and top artists.
- **Tag editor** for MP3 files, including album covers.
- **Backup and restore** of favorites, playlists, stats and settings, in one file.

<p>
  <img src="docs/screenshots/lyrics.png" width="260" alt="Timed lyrics with the current line highlighted">
  <img src="docs/screenshots/spectrum.png" width="260" alt="LED-style spectrum view">
  <img src="docs/screenshots/visuals.png" width="260" alt="Visuals: a glowing tunnel">
</p>

<img src="docs/screenshots/stats.png" width="260" alt="Your listening: the last 7 days, top songs and top artists">

### Unfolded

On a wide screen, your library and Now Playing sit side by side.

<img src="docs/screenshots/unfolded.png" width="700" alt="Unfolded: Home on the left, Now Playing on the right">

*Screenshots use invented artists, songs and listening stats.*

## Installing it

You need Android 13 or newer.

1. Download the APK from [Releases](https://github.com/rootghost88/whipsmart/releases).
2. Open it on the phone and allow the install.
3. Open Whipsmart and tap **Allow access** so it can read your music.

Updates install over the top and keep your data. Use **Settings > Backup** before uninstalling, because that deletes your playlists and stats.

## Good to know

- It plays files on the phone. It doesn't stream from Spotify or other services.
- The tag editor only works on MP3 files.
- These are built but haven't been tested on real hardware yet: Android Auto, the half-folded layout, and switching settings when Bluetooth headphones connect.

## Building it

You need JDK 21 and the Android SDK, including platform 37.2. Put the SDK's location in `local.properties`:

```properties
sdk.dir=/path/to/android-sdk
```

Then run the tests and build a debug version:

```sh
./gradlew testDebugUnitTest assembleDebug
```

Release builds (`./gradlew assembleRelease`) also need the signing key at `signing/whipsmart.keystore`. **It isn't in this repo, so keep a backup:** without that exact key, a new version can't install over the old one. The debug version is signed with your own SDK's key, so it may not install over a release version.

## How it's put together

Whipsmart is written in Kotlin with Jetpack Compose, and plays audio with AndroidX Media3 (ExoPlayer). The source is in `app/src/main/java/net/derekmacdonald/whipsmart`.

| File | What it handles |
|---|---|
| `PlaybackService.kt` | Playback, crossfade, notification and Android Auto |
| `Audio.kt`, `Fx.kt`, `Eq.kt` | Spectrum, volume leveling and equalizer |
| `Library.kt`, `Model.kt`, `Store.kt` | Reading the music library; favorites, playlists and play counts |
| `Ui.kt`, `Browse.kt`, `NowPlaying.kt`, `Extras.kt` | The main screens and settings |
| `MainWindowView.kt`, `Skins.kt` | The Classic view and `.wsz` skins |
| `Viz.kt` | Visuals |
| `Lyrics.kt`, `Id3.kt`, `TagEditor.kt` | Lyrics and MP3 tags |
| `Backup.kt`, `M3u.kt` | Backup, and playlist import and export |

## Credits

Whipsmart uses AndroidX, Jetpack Compose, Media3, Material Symbols and Kotlin, all under the Apache License 2.0. Online lyrics come from LRCLIB.
