# Sunshine Mobile

Turn an Android phone or tablet into a Moonlight host. No PC needed, and root only for automatic resolution.

> **Early release.** Expect bugs. Not all features are finished.

## What works
- Shows up in Moonlight automatically (no "Add manually" needed)
- Pairing and connecting
- Screen capture and video streaming (H.264)
- Touch and mouse input (basic, still buggy)
- Basic keyboard typing and scrolling
- Multi-touch (root only)
- Automatic resolution switch to match the Moonlight client (root only, see below)
- Settings screen (pointer speed, bitrate, frame rate)

## Not supported yet
- Audio
- Gamepads / controllers
- Error correction, so use fast 5 GHz Wi-Fi

## Setup
1. Download the latest APK from **Releases** and install it.
2. Open the app and tap **Enable remote input (Accessibility)**, then turn on **Sunshine Mobile input**.
   On Android 13+ you may first need to allow restricted settings (App info, ⋮ menu).
3. Tap **Start host** and accept the screen-capture prompt.
4. In Moonlight, pick the device and pair it.
5. In Moonlight, turn off "touchscreen as trackpad" so taps land where you touch.

## Automatic resolution (root, made for Android x86)
When a client connects, the display switches to the resolution chosen in Moonlight, and the
stream uses that resolution and frame rate. The old resolution comes back when you quit or
disconnect, when the client is silent for 15 seconds, or when you stop the host.

- Uses `wm size` and `wm density` through `su`. The monitor's real video mode and refresh rate
  do not change, so the monitor itself may show black bars.
- On by default on x86, off on other devices: **Settings > Display**. Allow root when asked.
- If the app was killed mid-stream, open it again to restore the display. By hand:
  `su`, then `wm size reset` and `wm density reset`.

## Multi-touch (root)
With root, touches are injected as real touchscreen events: several fingers, pinch and pen all
work, and taps do not need the Accessibility service (keyboard, scrolling and the right / middle
click actions still do). On by default on x86: **Settings > Multi-touch through root**.
Without root, touch uses the Accessibility service with one finger.

## GPUs without a video encoder (nouveau)
The host tries the hardware encoder first, then a software encoder, then a software encoder with
frames copied by the CPU. It moves on by itself when one does not start or gives no video within
3 seconds. Software encoding is limited to 720p at 60 fps and 12 Mbps to keep it fast. The display
itself still switches to the client's resolution. Change the limits in **Settings > Video**: lower the
height if it stutters, raise it if you have CPU to spare. If a hardware encoder gives a broken
picture, turn on **Force software encoder**.

## Requirements
Android 10 (API 29) or newer, and a Moonlight client on the same network.

## Reporting bugs
Open an issue and include the log from the app's **Copy log** button.

have fun :)
