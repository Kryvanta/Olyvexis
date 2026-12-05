# Olyvexis

Olyvexis gives Android phones a desktop with movable windows on an external display or in a browser over Wi-Fi. The phone works as a trackpad and keyboard.

[Tiếng Việt](README.vi.md)

## Requirements and compatibility

- Android 11+ and [Shizuku](https://shizuku.rikka.app/) are required.
- Wired display requires USB-C DisplayPort Alt Mode and a suitable cable or adapter. USB 3.0 or newer is recommended, but USB 3.0 data support alone does not guarantee video output. Without DisplayPort Alt Mode, wired output may not work. Turn off any vendor desktop mode before connecting.
- Wi-Fi browser mode needs a browser on the same network. It does not require USB-C DisplayPort Alt Mode or USB 3.0.
- Some Xiaomi and HyperOS devices may lack features. Results vary by model, Android and HyperOS versions, and vendor restrictions. Check compatibility before buying accessories or setting up a cable.

## Connect

1. Start Shizuku and grant Olyvexis permission.
2. Connect a compatible external display, or tap **Laptop** for browser mode.
3. For browser mode, open the shown address. No pairing code is required.

Anyone who can reach the address on the LAN can view and control the desktop while streaming is on. Stop streaming when finished. The HTTP fallback for TV browsers does not encrypt the desktop video or controls; use it only on a trusted network.

If the browser cannot connect, check that Shizuku is running, the phone and browser share a network, and the shown address is current. Restart browser streaming and reload the page if the connection ended. If a cable shows no picture, verify DisplayPort Alt Mode and try Wi-Fi browser mode to separate cable support from app setup.

## Build

Requires JDK 17 or 21 and Android SDK platform 35.

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

[AGPL-3.0](LICENSE) - Kryvanta
