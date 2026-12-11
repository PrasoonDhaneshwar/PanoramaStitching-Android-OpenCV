# PanoramaStitching-Android-OpenCV

This project is created using OpenCV-2.4.13.2 with NDK-17, since Stitcher functions were defined as a part of OpenCV in this version.

All Panoramas will be saved in /storage/emulated/0/Pictures

Download the APK from the [Releases page](https://github.com/PrasoonDhaneshwar/PanoramaStitching-Android-OpenCV/releases) to run it on your Android phone.

Both are debug builds signed with different keys, so uninstall 1.0 before installing 2.0.

## What's new in 2.0:

- Photos keep their aspect ratio when resized for stitching.
- "Save" needs at least two pictures. If saving fails, you can keep or discard the captured pictures.
- Denying a permission closes the app instead of asking repeatedly.
- Fixed a possible crash when leaving the app during processing.
- The APK includes `armeabi-v7a` libraries only.

## Building:

These steps are for the 3.0 work in progress. Requires JDK 17 or newer, the Android SDK (Gradle installs
NDK 30.0.16248370 and CMake 4.1.2 if their licenses are accepted) and the OpenCV 4.14.0 Android SDK from
the [OpenCV releases page](https://github.com/opencv/opencv/releases/tag/4.14.0). Add its location to
`local.properties`:

```
opencv4.dir=C\:/path/to/OpenCV-android-sdk
```

Then run `gradlew assembleDebug`.

## input:

![](images/3x4_Grid.jpg)

## output:

![](images/openCV_1614151340710.png)

## Usage:

Click on "Capture" and move the camera in such a way that some part of previous capture will be visible.
"Save" the Panorama.
