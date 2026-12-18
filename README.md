# PanoramaStitching-Android-OpenCV

This project is created using OpenCV-2.4.13.2 with NDK-17, since Stitcher functions were defined as a part of OpenCV in this version.

All Panoramas will be saved in /storage/emulated/0/Pictures

Download the APK from the [Releases page](https://github.com/PrasoonDhaneshwar/PanoramaStitching-Android-OpenCV/releases) to run it on your Android phone.

Both are debug builds signed with different keys, so uninstall 1.0 before installing 2.0.

## What's new in 3.0 (work in progress):

- A new look: Home, Camera, Stitching, Result and Settings screens, in light and dark themes.
- A live guide on the camera screen shows how much the view overlaps the photos already taken, with arrows and
  colours, a map of the photos, and a "Move slowly" cue (from the gyroscope) when you turn too fast.
- Two results from the same photos, **Panorama** (curved) and **Flat** (for walls, whiteboards and other
  flat things), to choose between. The one that uses more photos is shown first.
- Stitching shows its progress, with a percentage bar.
- Photos can also be picked from the gallery, in the app's own order.
- Pinch to zoom on the result. Rotate it, save it as JPG or PNG (with a quality setting) or share it.
- Settings for the theme, the format, the quality and automatic cropping.
- The camera screen turns with the phone, so panoramas can be taken in landscape. It stays the way it was for the first photo, and the pictures come out upright.
- White balance is held from the first photo so that colours match where photos join; exposure is left free and the stitcher levels it.
- Photos are matched with SIFT features, which joins photos that the default could not and lines up close objects.
- Panoramas keep walls and pillars upright by using a cylinder, and switch to a sphere by themselves when the photos reach far up or down.
- Stitching uses OpenCV 4.14 and the code is Java with native C++ for the heavy parts.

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

Press the camera button on the home screen, then take a photo and turn the phone slowly towards the next one.
The guide turns green when the view overlaps the last photo by about the right amount. Take two or more photos,
press "Stitch", pick Panorama or Flat, and "Save" or share it.

Run the unit tests with `gradlew testDebugUnitTest`. `StitchDeviceTest` stitches real photo sets on a device or
emulator; see the comment on the class for how to run it.
