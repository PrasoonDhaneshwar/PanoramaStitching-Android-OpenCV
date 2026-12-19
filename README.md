# Super Panorama (PanoramaStitching-Android-OpenCV)

An Android app that stitches photos into one picture with OpenCV. Take the photos with a live
overlap guide, or import them from the gallery, then choose how they are joined.

| Mode | Best for |
|---|---|
| **Panorama** | Landscapes and rooms, joined on a curved view |
| **Flat** | Walls, boards, documents and other flat things, kept straight |

Pictures are saved to `Pictures` on the phone.

![](store/screenshots/01-CameraGood.png) ![](store/screenshots/05-ResultPano.png)

## What's new in 3.0

- New look with light and dark themes, icons and arrows instead of text.
- Camera with a live overlap guide: green border when the overlap is good, red with an arrow when
  to move on or go back, plus a slow-down cue when you sweep too fast.
- Rows and columns (2x2, 3x2, 3x3 and more), with thumbnails and undo.
- Landscape camera, white balance lock and shutter sound.
- Import photos from the gallery.
- Choose Panorama or Flat after the photos are taken.
- Result screen with pinch to zoom, share, save, JPG or PNG and auto-crop.
- Better stitching: SIFT matching, even lighting and colour between photos, smarter seams.
- Works on Android 6.0 and newer, with the camera now on CameraX.
- Rebuilt on OpenCV 4.14, AGP 9 and NDK 30, with 16 KB page size support.

See [CHANGELOG.md](CHANGELOG.md) for earlier versions.

## Building

Requires JDK 17 or newer (Android Studio's bundled JDK works), the Android SDK (Gradle installs
NDK 30.0.16248370 and CMake 4.1.2 if their licenses are accepted) and the OpenCV 4.14.0 Android SDK
from the [OpenCV releases page](https://github.com/opencv/opencv/releases/tag/4.14.0). Add its
location to `local.properties`:

```
opencv4.dir=C\:/path/to/OpenCV-android-sdk
```

In Android Studio, set **Settings > Build Tools > Gradle > Gradle JDK** to JDK 17 or newer, then sync.
From a terminal, run `gradlew assembleDebug`. Add `-Pandroid.injected.build.abi=arm64-v8a` for a
faster build of one ABI.

## Older versions

1.0 and 2.0 used OpenCV 2.4.13.2 with NDK r17c. They are tagged `v1.0` and `v2.0`, and the 2.0 APK
is on the [Releases page](https://github.com/PrasoonDhaneshwar/PanoramaStitching-Android-OpenCV/releases).

## Example

![](images/3x4_Grid.jpg)

![](images/openCV_1614151340710.png)
