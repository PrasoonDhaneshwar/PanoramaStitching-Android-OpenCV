<div align="center">

<img src="store/feature-graphic-1024x500.png" alt="Super Panorama: take photos in any direction, get one wide picture" width="100%" />

**Take photos in any direction and get one wide picture: a live overlap guide, two stitching modes, all on your phone.**

![Platform](https://img.shields.io/badge/platform-Android%206.0%2B-3DDC84?logo=android&logoColor=white)
![Java](https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white)
![OpenCV](https://img.shields.io/badge/OpenCV-4.14-5C3EE8?logo=opencv&logoColor=white)
![CameraX](https://img.shields.io/badge/camera-CameraX-4285F4)
![16 KB pages](https://img.shields.io/badge/16%20KB%20pages-ready-brightgreen)

[**Releases**](https://github.com/PrasoonDhaneshwar/PanoramaStitching-Android-OpenCV/releases) · [**Changelog**](CHANGELOG.md) · Coming soon to Google Play

</div>

---

## ✨ What it does

- **Live overlap guide.** The camera border turns green when the overlap with the last photo is right and red with an arrow when to keep moving or go back. A slow-down cue appears if you sweep too fast.
- **Any direction.** Rows and columns (2x2, 3x2, 3x3 and more), with thumbnails, undo and retake.
- **Two modes, chosen after the shots.** **Panorama** joins landscapes and rooms on a curved view. **Flat** keeps walls, boards and documents straight. Preview both on the same photos, then save.
- **Import from the gallery** if you already have the photos.
- **Result screen.** Pinch to zoom, share, save as JPG or PNG, auto-crop.
- **Better joins.** SIFT matching, even light and colour between photos and smarter seams.
- **Camera extras.** Landscape camera, white balance lock and shutter sound.
- **Light and dark themes**, icons and arrows instead of long text, and labels for TalkBack.
- **Private and offline.** Everything is stitched on the phone. No account, no ads, no analytics.

Pictures are saved to `Pictures` on the phone.

## 📱 Screenshots

These are the Play Store images.

| Camera | Keep moving | Slow down | Stitching | Result | Settings |
|:---:|:---:|:---:|:---:|:---:|:---:|
| <img src="store/screenshots/01-CameraGood.png" width="130" alt="Camera with a green border when the overlap is good" /> | <img src="store/screenshots/02-CameraDown.png" width="130" alt="Camera with an arrow showing where to move" /> | <img src="store/screenshots/03-CameraSlow.png" width="130" alt="Camera asking for a slower sweep" /> | <img src="store/screenshots/04-Stitching.png" width="130" alt="Stitching progress" /> | <img src="store/screenshots/05-ResultPano.png" width="130" alt="Result with Panorama and Flat to choose from" /> | <img src="store/screenshots/06-Settings.png" width="130" alt="Settings" /> |

## 🎬 See it in action

**Camera guide:** the border turns green when the overlap is right, and an arrow shows where to move.

<img src="docs/gifs/camera-guide.gif" width="240" alt="Taking six photos with the green and yellow overlap guide" />

| Stitch | Panorama or Flat | Zoom | Save |
|:---:|:---:|:---:|:---:|
| <img src="docs/gifs/stitching.gif" width="190" alt="Stitching progress and the first result" /> | <img src="docs/gifs/modes.gif" width="190" alt="Switching from Panorama to Flat" /> | <img src="docs/gifs/zoom.gif" width="190" alt="Pinch to zoom into the result" /> | <img src="docs/gifs/save.gif" width="190" alt="Saving the picture" /> |

## 👇 Get started

1. Open the app and tap the camera, or pick photos from the gallery.
2. Take the first photo, then move the way the arrow points until the border turns green.
3. Take the next photo. Repeat until the picture is covered.
4. Tap **Stitch**, choose **Panorama** or **Flat**, then **Save** or **Share**.

## 🔨 Building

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

## 🛠️ Built with

- Java, Android Views and [CameraX](https://developer.android.com/media/camera/camerax)
- [OpenCV 4.14](https://opencv.org/) in C++ through the NDK and CMake (stitching, SIFT, seams, blending)
- Material Components, Android Gradle Plugin 9, NDK r30

## 🕰️ Older versions

1.0 and 2.0 used OpenCV 2.4.13.2 with NDK r17c. They are tagged `v1.0` and `v2.0`, and the 2.0 APK
is on the [Releases page](https://github.com/PrasoonDhaneshwar/PanoramaStitching-Android-OpenCV/releases).

![](images/3x4_Grid.jpg)

![](images/openCV_1614151340710.png)

---

<div align="center">
Made by <a href="https://github.com/PrasoonDhaneshwar">Prasoon Dhaneshwar</a>
</div>
