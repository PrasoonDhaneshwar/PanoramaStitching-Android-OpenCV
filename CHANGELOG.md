# Changelog

## 3.0 (unreleased)

- App renamed Super Panorama (application ID `com.prasoon.superpanorama`).
- New screens: home, camera with live overlap guide, import from gallery, result and settings.
- Panorama and Flat modes, chosen after the photos are taken.
- Rows and columns of photos, thumbnails, undo and retake.
- Pinch to zoom on the result, share, save as JPG or PNG, auto-crop.
- Landscape camera, white balance lock, shutter sound, slow-down cue.
- Stitching: SIFT matching, even light and colour, smarter seams, staged Panorama that starts small.
- CameraX camera, saving through MediaStore, minimum Android 6.0, target Android 16.
- OpenCV 4.14, NDK r30, AGP 9, 16 KB page size support, arm64-v8a, armeabi-v7a and x86_64.

## 2.0

- Photos keep their aspect ratio when resized for stitching.
- "Save" needs at least two pictures. If saving fails, you can keep or discard the captured pictures.
- Denying a permission closes the app instead of asking repeatedly.
- Fixed a possible crash when leaving the app during processing.
- The APK includes `armeabi-v7a` libraries only.

## 1.0

- First release: capture pictures and stitch them into a panorama with OpenCV 2.4.13.2.
