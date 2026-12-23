# Olyvexis

[![Android 11+](https://img.shields.io/badge/Android-11%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](#install)
[![Release](https://img.shields.io/github/v/release/Kryvanta/Olyvexis?style=flat-square)](https://github.com/Kryvanta/Olyvexis/releases)
[![License](https://img.shields.io/badge/License-AGPL--3.0-8B5CF6?style=flat-square)](LICENSE)

**Desktop mode for Android phones.** Run Android apps in movable windows on an external monitor or browser over Wi-Fi while the phone acts as trackpad and keyboard.

[Tiếng Việt](README.vi.md) - [Kryvanta](https://github.com/Kryvanta)

> **Experimental.** Uses virtual displays via Shizuku or Root; compatibility varies by device and ROM.

| Desktop mode | Phone trackpad |
| --- | --- |
| ![Olyvexis desktop with movable windows](docs/screenshots/desktop.jpg) | ![Olyvexis phone trackpad controller](docs/screenshots/phone-trackpad.jpg) |

## Highlights

- Resizable virtual display windows with workspaces and per-app DPI scaling.
- Output over USB-C DisplayPort Alt Mode / HDMI, Wi-Fi Laptop Mode, or phone preview.
- Built-in phone trackpad and keyboard input, with automatic USB/Bluetooth mouse capture.
- Game mode with 5-finger multi-touch keymap (`WASD`, mouse look, Gamepad), Mirrovex-compatible JSON profiles, drag-and-drop key editor (`F2`), and fullscreen auto-hide taskbar (`Esc` to reveal).
- Phone notifications shown on the desktop; click one to open its app.

## Install

Requires **Android 11+** and Shizuku (or Root) for virtual display access. Download `Olyvexis-<version>.apk` from [Releases](https://github.com/Kryvanta/Olyvexis/releases).

Build from source (JDK 17+ and Android SDK 35):

```bash
git clone --recurse-submodules https://github.com/Kryvanta/Olyvexis.git && cd Olyvexis
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

[AGPL-3.0](LICENSE) - Kryvanta
