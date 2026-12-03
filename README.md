# WristFlow

**Galaxy Watch → Bluetooth HID → Galaxy phone / Windows PC**

WristFlow is a watch-only Wear OS controller. The target phone or PC does not need a WristFlow companion app or receiver program. The watch advertises itself as a standard Bluetooth HID mouse/media controller.

## Implemented in this repository
- Wear OS app with Wear Material 3 interface.
- Bluetooth HID Device profile registration and pairing/discovery controls.
- HID mouse reports: pointer movement, wheel scrolling, left click.
- Consumer-control reports: volume up/down and previous/next media.
- Gyroscope gestures with dead-zone/re-arm logic to reduce repeated accidental actions.
- Accelerometer double-flick gesture for left click.
- Media and Air Mouse modes; selected mode is saved locally.
- GitHub Actions workflow to build a debug APK and upload it as an artifact.

## Gesture map

| Mode | Wrist action | HID action |
|---|---|---|
| Media | Roll wrist left/right | Volume down/up |
| Media | Twist wrist left/right | Previous/next track |
| Media | Tilt wrist forward/back | Scroll wheel |
| Both | Two quick wrist flicks | Left click |
| Air Mouse | Rotate wrist | Move pointer |
| Watch screen | Tap on-screen controls | Click, volume, previous/next |

Gesture thresholds are starting values, not universal calibration values. Watch orientation and sensor sensitivity vary by wearer and device.

## Pairing
1. Install and open WristFlow on the Galaxy Watch.
2. Tap Start Bluetooth HID and grant Bluetooth permissions.
3. Tap Make watch discoverable.
4. On the Galaxy phone or Windows PC, open Bluetooth settings and pair with WristFlow.
5. Keep WristFlow open on the watch while using live gestures. Android may unregister a Bluetooth HID app when it is no longer in the foreground.

## Build APK without a computer
1. Open the repository Actions tab.
2. Select Build WristFlow Wear APK.
3. Run the workflow if the run button is available.
4. Open the completed run and download wristflow-wear-apk.
5. Install the APK on the watch.

Every push to main and pull request to main also runs the build workflow.

## Important hardware/OS limitation
The Android SDK exposes BluetoothHidDevice, registerApp, and sendReport APIs, but a device's Bluetooth firmware must also provide the HID Device profile. Some Wear OS firmware builds may not expose it. WristFlow reports this at runtime instead of pretending pairing succeeded. The actual Galaxy Watch model and firmware must be tested.

A Galaxy Watch has no sensor that can directly detect thumb-to-index-finger contact. This implementation uses its accelerometer and gyroscope instead. App-specific Shorts/Reels navigation is not guaranteed: the receiving app decides how to interpret standard HID media and scroll events.

## Project
- wear/ — standalone Wear OS app.
- .github/workflows/build.yml — cloud APK build.
