# CAM X-7

Native Android camera application built with Kotlin and CameraX.

## Implemented in source
- Live camera preview.
- Photo capture saved to Pictures/CAM X-7.
- Video recording saved to Movies/CAM X-7.
- Front and rear camera switching.
- Pinch gesture digital zoom (within the camera's reported zoom range).
- Tap-to-focus and metering.
- Runtime camera and microphone permission requests.
- Portrait camera interface.

## Build
The GitHub Actions workflow is configured to build a debug APK on pushes to `main` that modify Kotlin, XML, Gradle Kotlin DSL, or the workflow file. Open the Actions tab and download the `CAM-X-7-debug` artifact after a successful run.

## Not implemented / not verified yet
This project does not currently claim computational photography or full parity with SmoothCam. RAW/DNG capture, HDR processing, night stacking, optical/electronic stabilization controls, manual shutter/ISO/focus, LUT import/rendering, slow motion, timelapse, gallery/editor, and advanced AI features require separate implementations and compatible hardware/API support. The public SmoothCam website is a UI/feature reference, not a native camera engine.

## Technical
- Application ID: `com.zora.camx7`
- Version: `1.0.0`
- Minimum Android: API 26
- Camera stack: AndroidX CameraX
