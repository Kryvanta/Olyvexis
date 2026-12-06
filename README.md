# Olyvexis

[![Android 11+](https://img.shields.io/badge/Android-11%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](#install)
[![Release](https://img.shields.io/github/v/release/Kryvanta/Olyvexis?style=flat-square)](https://github.com/Kryvanta/Olyvexis/releases)
[![License](https://img.shields.io/badge/License-AGPL--3.0-8B5CF6?style=flat-square)](LICENSE)

**Desktop mode for Android phones.** Olyvexis gives Android a desktop with movable windows on an external display or in a browser over Wi-Fi, while the phone works as a trackpad and keyboard.

[Tiếng Việt](README.vi.md) - Developed by [Kryvanta](https://github.com/Kryvanta) - See also: [iDesk](https://github.com/Kryvanta/iDesk), [Mirrovex](https://github.com/Kryvanta/Mirrovex), [Trilith](https://github.com/Kryvanta/Trilith)

> **Experimental.** Olyvexis relies on [Shizuku](https://shizuku.rikka.app/) and Android virtual displays without root, so behavior varies by device model, ROM and Android version.

| Desktop mode | Phone trackpad |
| --- | --- |
| ![Olyvexis desktop with movable windows and widgets](docs/screenshots/desktop.jpg) | ![Olyvexis phone trackpad controller](docs/screenshots/phone-trackpad.jpg) |

## Features

- **Per-window virtual displays**: open Android apps inside movable, resizable desktop windows driven via Shizuku, with per-window layout refit, aspect-ratio controls, and per-app DPI density presets (85% / 100% / 125%).
- **Workspaces & layouts**: 4 virtual workspaces (`Meta + 1..4` to switch, `Meta + Shift + 1..4` to move windows, taskbar pills) and saved multi-window layout presets launchable from Settings or Spotlight.
- **Display modes**: stream over USB-C DisplayPort Alt Mode / HDMI, open the desktop in a laptop or TV browser over Wi-Fi (with QR quick-connect and mDNS discovery), or preview directly on the phone.
- **Laptop Mode 2.0**: two-way browser-to-phone clipboard sync, drag-and-drop file upload and download over LAN (`Download/Olyvexis`), and quick Back / Spotlight controls in the browser HUD.
- **Desktop tools**: taskbar, app drawer, widgets, clipboard history, draggable floating Settings window, display scaling presets and keyboard shortcuts.
- **Phone controller**: multi-touch trackpad, on-screen keyboard toggle, Wi-Fi display controls and in-app Settings with custom keyboard shortcuts.
- **Updates in the app**: check GitHub Releases directly from Settings.

## Requirements and compatibility

- Android 11+ and [Shizuku](https://shizuku.rikka.app/) are required.
- **Wired display**: requires USB-C DisplayPort Alt Mode and a compatible cable or adapter. USB 3.0 data support alone does not guarantee video output. Turn off any vendor desktop mode (Samsung DeX, Honor PC mode) before connecting.
- **Wi-Fi browser (Laptop mode)**: requires a browser on the same Wi-Fi network; does not need DisplayPort Alt Mode or USB 3.0.
- **Device notes**: some Xiaomi and HyperOS devices restrict virtual displays or background permissions. Verified behavior varies by model, Android version and vendor firmware.

## First-time setup

### 1. Start Shizuku (Non-Root Wireless Debugging or 1-tap Root)

1. Install [Shizuku](https://shizuku.rikka.app/) and enable Developer Options on your phone (`Settings > About phone`, tap **Build number** 7 times).
2. Connect to Wi-Fi, enable **Wireless debugging** in Developer Options, and open Shizuku.
3. Tap **Pair** in Shizuku, choose **Pair device with pairing code** in Wireless debugging, and enter the 6-digit code in Shizuku's notification.
4. Tap **Start** in Shizuku, then open Olyvexis and grant permission. After each phone reboot, open Shizuku and tap **Start** again.
5. **Root option**: On devices rooted with KernelSU or Magisk, tap **Start Shizuku via Root** directly in the Olyvexis onboarding guide. `ShellContext` supports both UID 2000 (`com.android.shell`) and UID 0 (`android`). On Xiaomi / HyperOS devices, **Settings > Unlock external display (HyperOS / Root)** applies `persist.security.adbinput`, desktop/freeform flags, orientation unlock, and Root `am start --display` fallback (hardware USB 2.0 ports without DP Alt Mode still require Laptop mode or a DisplayLink adapter).

### 2. Connect a screen or browser

1. Connect a compatible external display over USB-C / HDMI, or tap **Laptop** for browser mode.
2. For browser mode, open the shown `https://` address on the same Wi-Fi (no pairing code required).
3. On first visit over HTTPS, your browser shows a self-signed certificate warning: choose **Advanced** and proceed to open the desktop. Use the HTTP fallback only for TV browsers on a trusted network.

Anyone who can reach the address on the LAN can view and control the desktop while streaming is on. Stop streaming when finished. The HTTP fallback for TV browsers does not encrypt desktop video or controls; use it only on a trusted network.

If the browser cannot connect, check that Shizuku is running, the phone and browser share a network, and the shown address is current. Restart browser streaming and reload the page if the connection ended. If a cable shows no picture, verify DisplayPort Alt Mode and try Wi-Fi browser mode to separate cable support from app setup.

## Install

Download `Olyvexis-<version>.apk` from [Releases](https://github.com/Kryvanta/Olyvexis/releases) and install it on Android 11+.

To build from source (JDK 17 or 21 and Android SDK platform 35):

```bash
git clone https://github.com/Kryvanta/Olyvexis.git && cd Olyvexis
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Development

| Path | Role |
| --- | --- |
| `app/.../desktop/` | Window manager, taskbar, widgets, settings window and desktop UI |
| `app/.../display/` | Virtual display lifecycle and wired external display detection |
| `app/.../input/` | Touch-to-mouse translation, browser input and hardware input forwarding |
| `app/.../stream/` | Local HTTPS / WebSocket desktop streamer, file transfer store, QR encoder and mDNS advertiser |
| `app/.../shizuku/` | Privileged shell service, windowing overrides and display recovery |
| `app/.../onboarding/` | First-run Shizuku setup guide |
| `app/.../ui/` | Phone trackpad controller, sheets and theming |
| `app/.../update/` | Crash reporting and release update checker |

```bash
./gradlew assembleDebug lintDebug
```

- Push a `v*` tag (for example `v0.3.0`) to build and publish a signed release APK via GitHub Actions.

[AGPL-3.0](LICENSE) - Kryvanta - Olyvexis is not affiliated with Google, Shizuku or any device vendor.
