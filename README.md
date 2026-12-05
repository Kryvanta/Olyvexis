# Olyvexis

Olyvexis gives Android phones a desktop with movable windows on an external display or in a browser over Wi-Fi. The phone works as a trackpad and keyboard.

[Tiếng Việt](README.vi.md)

## Requirements and compatibility

- Android 11+ and [Shizuku](https://shizuku.rikka.app/) are required.
- Wired display requires USB-C DisplayPort Alt Mode and a suitable cable or adapter. USB 3.0 or newer is recommended, but USB 3.0 data support alone does not guarantee video output. Without DisplayPort Alt Mode, wired output may not work. Turn off any vendor desktop mode before connecting.
- Wi-Fi browser mode needs a browser on the same network. It does not require USB-C DisplayPort Alt Mode or USB 3.0.
- Some Xiaomi and HyperOS devices may lack features. Results vary by model, Android and HyperOS versions, and vendor restrictions. Check compatibility before buying accessories or setting up a cable. A recorded pass is **verified**; an untested combination is **untested**, not unsupported. Mark **unsupported** only when a specific combination has a confirmed limitation.

### Observed test run

| Date | Phone and build | Client and connection | Observed result | Not tested |
| --- | --- | --- | --- | --- |
| 2026-12-05 | Galaxy Z Flip5 (SM-F731B), Android 15 (`F731BXXS5EYI1-onigiri-3e74309`), Olyvexis 0.2.4 direct-access isolated audit build | macOS client over Wi-Fi LAN (`192.168.1.242`), HTTP/WS (`:8765`) and HTTPS/WSS (`:8766`) | Direct WS and WSS connected without a pairing code, received `1920x1080` `hello` and H.264 video frames, and accepted input; phone UI showed the LAN-access warning and live viewer count; two concurrent viewers remained independent; 9th simultaneous handshake and 17th simultaneous socket were rejected; 8 stalled incomplete handshakes timed out and closed in ~4.5s and a valid client connected afterward. | Stalled writes, stop/restart UI cycle, wired display, phone/TV browsers, and other ROMs. |
| 2026-12-05 | Galaxy Z Flip5 (SM-F731B), Android 15, Olyvexis 0.2.4 isolated audit build (before direct LAN access change) | Chrome 138 on macOS 15.8.1, Wi-Fi LAN, HTTPS/WSS | Browser displayed the live 1920x1080 desktop with WebCodecs; HTTP and HTTPS served the page; four wrong codes were rejected and the fifth was rate limited; the ninth simultaneous handshake was reset. | Superseded by direct-access build above. |

The live browser view contained personal app content, so no screenshot was saved or published from this run.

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
