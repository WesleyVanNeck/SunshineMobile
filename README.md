# Sunshine Mobile

Turn an Android phone or tablet into a Moonlight host. No PC needed. Root is optional: it adds gamepads, multi-touch and automatic resolution.

> **Early release.** Expect bugs. Not all features are finished.

## What works
- Shows up in Moonlight automatically (no "Add manually" needed)
- Pairing and connecting
- Screen capture and video streaming (H.264)
- Touch and mouse input (basic, still buggy)
- Basic keyboard typing and scrolling
- Audio (stereo)
- Error correction for video and audio
- Gamepads and multi-touch (root only)
- Start on boot, and restart after being killed (root)
- Automatic resolution switch to match the Moonlight client (root only, see below)
- Bigger text and buttons on high resolutions (root)
- Streaming through Tailscale or ZeroTier
- Settings screen (pointer speed, bitrate, frame rate)

## Not supported yet
- Gamepad rumble, motion sensors and touchpads
- Real surround sound: 5.1 / 7.1 clients connect, but hear stereo on all speakers
- Audio from apps that forbid audio capture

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
- **Bigger text and buttons:** while streaming, the interface grows with the resolution, so 4K is not
  tiny. Change the size (50-200%) or turn it off in
  **Settings > Display**.
- If the app was killed mid-stream, open it again to restore the display. By hand:
  `su`, then `wm size reset` and `wm density reset`.

## Root access
- **Magisk** and the `su` of Android x86 ask for permission the first time.
- **KernelSU** and **APatch** never ask. Open their manager app, allow **Sunshine Mobile** under
  Superuser, then close and reopen Sunshine Mobile.

Turning on a root option in Settings checks whether root works.

## Tailscale and ZeroTier
1. Install the VPN app on this device and on the Moonlight client, and join the same network on both.
2. In Moonlight choose **Add manually**: a VPN does not pass on automatic discovery. The address is at
   the top of the app, for example `Tailscale 100.101.102.103`. ZeroTier shows up as `VPN`.
3. Pair as usual.

- If the VPN app has split tunneling, do not exclude Sunshine Mobile.
- Use the IPv4 address. Tailscale's IPv6 address works too, but without error correction for video.
- If the picture stutters, lower the bitrate in Moonlight. The host follows it, up to **Maximum bitrate**.
- With your own VPN firewall rules, allow TCP 47984, 47989, 48010 and UDP 47998-48000.

Under **Settings > Running**:
- **Keep running** (root, on by default on x86): the host comes back within seconds when Android, a task
  killer or a force-stop ends it. Use **Stop host** to really stop it. A client that was connected
  has to reconnect.
- **Start host on boot** (off by default): with root the host starts by itself. Without root you get a
  notification to tap.

Both let the app capture the screen without asking each time. With a PIN or password, the host can
only start after the device has been unlocked.

## On-screen keyboard with a physical keyboard connected (root)
Android normally hides its own keyboard while a physical one is connected. Sunshine Mobile turns on
Android's setting to show it anyway. On by default on x86, and it stays on after the host stops. Turn it
off in Settings.

## Gamepads (root)
Gamepads connected to the Moonlight client appear on the host as wired Xbox 360 controllers, up to
16 at once. They are unplugged when the client disconnects. The kernel needs `/dev/uhid`, which
Android normally has.

## Error correction
Lost packets are rebuilt by the client instead of freezing the picture until the next key frame.
The default adds 20% extra data on top of the video bitrate. Raise it in **Settings > Video** on bad
Wi-Fi, or set it to 0 on a cable.

## Multi-touch (root)
With root, touches are injected as real touchscreen events: several fingers, pinch and pen all
work, and taps do not need the Accessibility service (keyboard, scrolling and the right / middle
click actions still do). On by default on x86: **Settings > Multi-touch and gamepads through root**.
Without root, touch uses the Accessibility service with one finger.

## GPUs without a video encoder (nouveau)
The host tries the hardware encoder first, then a software encoder, then a software encoder with
frames copied by the CPU. It moves on by itself when one does not start or gives no video within
3 seconds. Software encoding is limited to 720p at 60 fps and 12 Mbps to keep it fast. The display
itself still switches to the client's resolution. Change the limits in **Settings > Video**: lower the
height if it stutters, raise it if you have CPU to spare. If a hardware encoder gives a broken
picture, turn on **Force software encoder**.

## Requirements
Android 10 (API 29) or newer, and a Moonlight client on the same network or VPN.

## Reporting bugs
Open an issue and include the log from the app's **Copy log** button.

have fun :)
