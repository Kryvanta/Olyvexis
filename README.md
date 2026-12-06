# Olyvexis

Olyvexis gives Android phones a desktop with movable windows on an external display or in a browser over Wi-Fi. The phone works as a trackpad and keyboard.

[Tiếng Việt](README.vi.md)

| Desktop mode | Phone trackpad |
| --- | --- |
| ![Olyvexis desktop with movable windows and widgets](docs/screenshots/desktop.jpg) | ![Olyvexis phone trackpad controller](docs/screenshots/phone-trackpad.jpg) |

## Requirements and compatibility

- Android 11+ and [Shizuku](https://shizuku.rikka.app/) are required.
- **Wired display**: requires USB-C DisplayPort Alt Mode and a compatible cable or adapter. USB 3.0 data support alone does not guarantee video output. Turn off any vendor desktop mode (Samsung DeX, Honor PC mode) before connecting.
- **Wi-Fi browser (Laptop mode)**: requires a browser on the same Wi-Fi network; does not need DisplayPort Alt Mode or USB 3.0.
- **Device notes**: some Xiaomi and HyperOS devices restrict virtual displays or background permissions. Verified behavior varies by model, Android version, and vendor firmware.

## First-time setup

### 1. Start Shizuku (no root, no PC)

1. Install [Shizuku](https://shizuku.rikka.app/) and enable Developer Options on your phone (`Settings > About phone`, tap Build Number 7 times).
2. Connect to Wi-Fi, enable **Wireless Debugging** in Developer Options, and open Shizuku.
3. Tap **Pair** in Shizuku, choose **Pair device with pairing code** in Wireless Debugging, and enter the 6-digit code in Shizuku's notification.
4. Tap **Start** in Shizuku, then open Olyvexis and grant permission. Note: after every phone reboot, open Shizuku and tap **Start** again.

### 2. Connect a screen or browser

1. Connect a compatible external display over USB-C/HDMI, or tap **Laptop** for browser mode.
2. For browser mode, open the shown `https://` address on the same Wi-Fi (no pairing code required).
3. On first visit over HTTPS, your browser shows a self-signed certificate warning: choose **Advanced** and proceed to open the desktop. Use the HTTP fallback only for TV browsers on a trusted network.

Anyone who can reach the address on the LAN can view and control the desktop while streaming is on. Stop streaming when finished. The HTTP fallback for TV browsers does not encrypt the desktop video or controls; use it only on a trusted network.

If the browser cannot connect, check that Shizuku is running, the phone and browser share a network, and the shown address is current. Restart browser streaming and reload the page if the connection ended. If a cable shows no picture, verify DisplayPort Alt Mode and try Wi-Fi browser mode to separate cable support from app setup.

## Build

Requires JDK 17 or 21 and Android SDK platform 35.

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

[AGPL-3.0](LICENSE) - Kryvanta
