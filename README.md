# Axiom Cam 0.5

A Flutter camera with Camera2 capture and an offline C++17 engine. The Android 12+ app saves JPEG files under Pictures/Axiom.

## Getting a photo

- RAW · AXIOM uses a Bayer sensor frame. The app prefers this input when available. If the stream does not fit or the device lacks RAW, it displays JPEG. Missing calibration during development causes a visible switch to JPEG and requires another shutter press.
- JPEG · AXIOM runs the custom pipeline on a camera-processed image. Tap the sparkle to switch to JPEG · ORIGINAL, which preserves the camera JPEG. Switch RAW off to access these modes.
- Tap the photo-plus icon to enhance an existing image. The system picker grants access to the selected image. A new JPEG is saved without changing the original. The gallery button opens the latest result. Oversized imports are scaled to a memory budget up to 32 MP. Transparency is composited over white.
- The tuning panel controls shadows, highlight compression and exposure offset for processing. The live preview uses the camera feed and does not simulate the final render.

## How it works

Java supplies the sensor's dynamic or static black and white levels, Bayer order, white balance and colour matrix. The engine subtracts black levels, applies per-site gains, reconstructs missing green and diagonal channels with gradient weights and converts to linear RGB. For JPEG or imported pixels it instead linearizes decoded sRGB.

A sparse scene sample estimates brightness percentiles and local noise. Neighbour weights fall as luminance differences increase. Three rotating scanlines provide local detail, noise reduction and chroma smoothing without another full-size floating-point buffer. A noise gate limits sharpening, while the scene and the user's curve jointly map brightness. Chroma is compressed toward neutral when a channel would clip. The final encoding uses the sRGB transfer function.

Android supplies camera access, calibration metadata, preview, system image codecs, storage and the picker. This is single-frame processing. It cannot reconstruct clipped data or infer absent texture. RAW colour depends on calibration and lens shading. The app currently targets portrait orientation.

## Build and validation

Actions → Axiom Cam Android → successful run → AxiomCam-test. Unzip and install the APK. Temporary test signatures may differ between builds.

Use Flutter 3.50.4, Java 21, Android SDK, NDK 28.2.13676358, CMake 3.22.1, Bash, Python 3 and g++ on Linux. Start in a clean checkout. Edit native/ for native changes.

```sh
bash prepare.sh
dart --enable-asserts test/check.dart
g++ -std=c++17 test/film.cpp -o /tmp/check && /tmp/check
dart analyze lib
flutter build apk --release
```

Tests cover four CFA layouts, padded rows, a neutral ramp, a noisy patch and an edge, and exposure curves. CI checks two emulator shutter events and JPEG publication. Check colour accuracy, faces, fine texture, focus, thermal behaviour and low light on physical devices.
