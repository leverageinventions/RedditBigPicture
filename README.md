# Reddit BigPicture (Notification Image Expander)

A lightweight, universal **Xposed / LSPosed / Vector** module that promotes notification `largeIcon` images to full-size expandable `Notification.BigPictureStyle` previews — preserving the original image resolution before Android downscales it to a thumbnail.

## The Problem

Many Android apps (such as **Reddit**) attach post or deal images only as a `largeIcon` while using `BigTextStyle` (or no style at all), instead of Android's standard `BigPictureStyle`. As a result:

- Expanding the notification never shows the image in full size.
- Android's `Notification.Builder.build()` automatically downscales `largeIcon` bitmaps to small thumbnail dimensions (e.g., ~135 px on high-DPI displays).

## How It Works

1. Hooks `Notification.Builder.setLargeIcon(Bitmap)` and `setLargeIcon(Icon)` inside the scoped app process to capture the original full-resolution `Bitmap` in a `WeakHashMap` (zero memory leaks).
2. Hooks `Notification.Builder.build()` *before* Android downscales `largeIcon`, applies `Notification.BigPictureStyle` with the original full-resolution bitmap, and preserves the notification title, summary text, and action buttons.
3. Safely skips:
   - Notifications without a `largeIcon`
   - Notifications that already use `BigPictureStyle`
   - Group summary notifications (`FLAG_GROUP_SUMMARY`)
   - Tiny icons (`< 48x48 px`)

## Features

- **Full-resolution previews:** Captures the image before Android shrinks it, avoiding pixelated thumbnails.
- **Universal scope:** Pre-configured for Reddit (`com.reddit.frontpage`), and works on any other app you enable in your Xposed manager's scope.
- **Ultra-lightweight & zero permissions:** No background services, no UI, no storage/network permissions, and no system partition modifications (fully compatible with RAM-only temporary root).
- **Non-intrusive:** Preserves original notification channels, tap actions, and action buttons.

## Requirements

- Android 8.0+ (tested on **Android 16 / One UI 8.0**)
- An active Xposed framework (**Vector**, **LSPosed**, or compatible)

## Installation

1. Download the latest APK from [Releases](https://github.com/leverageinventions/RedditBigPicture/releases) (or from the **Actions** tab artifacts).
2. Install the APK on your device.
3. Open **Vector / LSPosed → Modules → Reddit BigPicture** and enable it.
4. Select the target apps in the module scope (e.g., **Reddit** or any other app whose notification thumbnails don't expand).
5. Force-stop the target app(s) so the hook takes effect on the next notification.

## Building from Source

This repository includes a GitHub Actions workflow (`.github/workflows/build.yml`) that builds the APK automatically using JDK 17 and Gradle 8.7:

```bash
gradle assembleDebug
```

## License

Released under the [GPL-3.0 License](https://github.com/leverageinventions/RedditBigPicture/blob/main/LICENSE).
