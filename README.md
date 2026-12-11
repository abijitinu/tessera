# Dotshot

A camera for Android that turns everything you point it at into real pixel art, live.

<a href="https://github.com/abijitinu/dotshot/releases/latest/download/dotshot.apk"><img src="https://img.shields.io/badge/Download-APK-FF6B5E?style=for-the-badge&logo=android&logoColor=white" alt="Download the APK" height="40"></a>

Free, no ads, no tracking. Android 10 or newer.

<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="240" alt="Live view with the four-shade Pocket palette"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="240" alt="A photo in the Dusk palette, ready to save">

- **Live preview.** The viewfinder shows the finished picture, so what you see is what you get.
- **Real pixel art.** Pictures are 32 to 240 pixels across with a limited palette, saved as lossless PNG at actual size or enlarged with square pixels.
- **Scene palettes.** Picks the best 8 or 16 colours for whatever the camera sees, and keeps them steady from frame to frame.
- **Eight fixed palettes**, including four-shade handheld green, arcade and home computer colours, neon, dusk, amber, gray and two-colour ink.
- **Dithering**: ordered grid, Floyd-Steinberg scatter, or none.
- **Change anything after the shot.** The full photo is kept until you leave it.
- **Gallery photos** work too, through the system photo picker, with no storage permission.
- **Private.** The only device permission is the camera. No internet, ads or tracking.

## Download

1. On your phone, download [**dotshot.apk**](https://github.com/abijitinu/dotshot/releases/latest/download/dotshot.apk).
2. Open the downloaded file and tap **Install**. The first time, Android asks you to allow installs
   from your browser or file manager.

No account or password is needed. Release notes for every version are on the
[releases page](https://github.com/abijitinu/dotshot/releases).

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
git tag -a v1.1.0 -m "Dotshot 1.1.0" && git push origin v1.1.0
```

The [release workflow](.github/workflows/release.yml) tests, builds and signs the APK and attaches
it to a GitHub release.

## How it works

Everything is in [`engine/`](app/src/main/java/io/github/abijitinu/dotshot/engine), plain Kotlin with no Android code:

1. The middle of the frame is cropped to the chosen shape and averaged down to one colour per pixel.
2. Contrast and saturation are lifted a little, since averaging dulls colours.
3. Each pixel is matched to the palette in OKLab, a colour space where distance matches what the eye sees. Single-hue palettes match on brightness alone, after stretching the picture's brightness over every shade.
4. Scene palettes come from k-means clustering, which starts from the previous frame's answer to keep the live view from flickering.

The camera feed is used directly as the picture: pixel art needs so little detail that a separate full-resolution capture would add delay for nothing.

The icon is drawn from a text grid in [`tools/make_icon.py`](tools/make_icon.py).

## License

Dotshot is free software under the [GNU General Public License v3.0 or later](LICENSE).
