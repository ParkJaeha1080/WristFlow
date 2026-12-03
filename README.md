# WristFlow

Galaxy Watch as a direct Bluetooth HID controller. No Android phone companion app and no Windows receiver app.

## Architecture
- One Wear OS app on the Galaxy Watch.
- The watch registers as a Bluetooth HID combo device (mouse + consumer-control media keys).
- Pair the watch directly from Android or Windows Bluetooth settings.
- GitHub Actions builds the Wear OS APK on every push and manual workflow dispatch.

Compatibility note: Android exposes the Bluetooth HID Device API, but whether a particular Wear OS firmware exposes HID_DEVICE is device/vendor dependent. WristFlow checks this at runtime. Test on the actual watch.

## Controls
- Air Mouse: wrist rotation moves pointer; on-screen button clicks.
- Media: wrist roll changes volume; wrist yaw sends next/previous media; pitch sends scroll.
- Pairing: start HID, make watch discoverable, then pair WristFlow from the target device Bluetooth settings.

## Build
GitHub Actions → Build WristFlow Wear APK → download wristflow-wear-apk.

A watch has no sensor that detects thumb-to-index contact. This watch-only version uses IMU gestures instead. Shorts/Reels navigation is app-dependent; standard HID scroll/media actions may not map identically in every app.
