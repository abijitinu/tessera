# Tessera

A camera for Android that remixes everything you point it at, live: pixel art, mosaics, film grain,
kaleidoscopes, tilt-shift, double exposure, glass, halftone, ASCII and more. The Android sibling of the Tessera web app.

<a href="https://github.com/abijitinu/tessera/releases/latest/download/tessera.apk"><img src="https://img.shields.io/badge/Download-APK-FF6B5E?style=for-the-badge&logo=android&logoColor=white" alt="Download the APK" height="40"></a>

Free, no ads, no tracking. Android 10 or newer.

<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="200" alt="Live kaleidoscope view"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="200" alt="A mosaic painted over part of a photo"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="200" alt="Live halftone view">

- **18 effects, live in the viewfinder.** Pixel, Mosaic, Film, Print, Double exposure, Crowd,
  Tilt-shift, Kaleido, Shuffle, Fold, Fluted glass, Stretch, Halftone, Bitmap, ASCII, Low poly, Glitch and
  Duotone, each with its own detail and style settings.
- **Double exposure** takes two shots in a row, from either camera, and layers them as film would.
- **Crowd** gathers moments for a few seconds and lays everyone who moved over the empty scene,
  so one place fills with people from many moments. Hand-held works; a tripod is cleaner Use the timer, or
  Tap mode to pick each moment yourself.
- **Shoot and it's saved.** Every shot goes straight to Pictures/Tessera at the camera's full
  resolution: pixel art as lossless PNG, photographic looks as JPEG.
- **A real camera.** Pinch or tap the zoom steps, including ultra-wide where the phone has it,
  tap to focus, and switch lenses on phones that list them separately.
- **PRO controls.** Exposure, ISO, shutter speed, focus distance and white balance on curved
  dials, with a live readout, plus Night, HDR and Portrait from the phone maker where the phone
  offers them to apps. Controls a phone doesn't allow are hidden.
- **Your pictures, one tap away.** The thumbnail next to the shutter opens them. Swipe through,
  share, edit or delete.
- **Paint where the effect goes.** In the editor, paint over part of a photo with your finger and
  only that part gets the effect, such as pixelating just the flowers in a vase.
- **Edit any time.** Tessera keeps each shot's original photo, so you can change the effect later.
- **Pixel art tools**: scene palettes that pick the best 8 or 16 colours, 10 fixed palettes, grid or
  scatter dithering, and 32 to 240 pixels across.
- **Portrait and landscape**, square, 3:4 and 4:3 shapes, front and back cameras, volume-key shutter.
- **Gallery photos** work too, through the system photo picker, with no storage permission.
- **Private.** No ads or tracking. Tessera uses the internet only to ask GitHub for a newer
  version (once a day, or when you tap Check for updates under App) and to download it; Android
  asks you to confirm before anything is installed.

## Download

1. On your phone, download [**tessera.apk**](https://github.com/abijitinu/tessera/releases/latest/download/tessera.apk).
2. Open the downloaded file and tap **Install**. The first time, Android asks you to allow installs
   from your browser or file manager.

No account or password is needed. Release notes for every version are on the
[releases page](https://github.com/abijitinu/tessera/releases).

## Building

You need JDK 17 or newer and the Android SDK (platform 36).

```bash
./gradlew assembleRelease
```

The unsigned APK ends up in `app/build/outputs/apk/release/`. Run the tests with:

```bash
./gradlew testDebugUnitTest
```

## Releasing

Raise `versionCode` and `versionName` in `app/build.gradle.kts`, add a changelog at
`fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`, then push a matching tag:

```bash
git tag -a v1.1.0 -m "Tessera 1.1.0" && git push origin v1.1.0
```

The [release workflow](.github/workflows/release.yml) tests, builds and signs the APK and attaches
it to a GitHub release.

## How it works

Everything is in [`engine/`](app/src/main/java/io/github/abijitinu/tessera/engine), plain Kotlin with no Android code
apart from drawing text for ASCII:

- **Pixel effects** crop and average the picture down to one colour per pixel, then match each pixel
  to a palette in OKLab, a colour space where distance matches what the eye sees. Scene palettes come
  from k-means clustering that starts from the previous frame's answer, so the live view doesn't
  flicker. Film and Print then soften the blocks and add grain or ink-on-paper texture.
- **Tessera effects** are ported from the web app: tiles that are moved, flipped and turned for
  Kaleido, Shuffle and Fold; lens-like strips for Fluted glass; Bowyer–Watson triangulation for Low
  poly; Atkinson dithering for Bitmap; and so on.
- **Painted areas** are stored as a fine mask in fractions of the picture, so they fit any size.
  Pixel effects snap the area to whole blocks.

The icon is drawn from a text grid in [`tools/make_icon.py`](tools/make_icon.py).

## License

Tessera is free software under the [GNU General Public License v3.0 or later](LICENSE).
