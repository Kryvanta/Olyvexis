# Olyvexis

[![Android 11+](https://img.shields.io/badge/Android-11%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](#cài-đặt)
[![Release](https://img.shields.io/github/v/release/Kryvanta/Olyvexis?style=flat-square)](https://github.com/Kryvanta/Olyvexis/releases)
[![License](https://img.shields.io/badge/License-AGPL--3.0-8B5CF6?style=flat-square)](LICENSE)

**Desktop mode cho điện thoại Android.** Chạy Android app trong các cửa sổ trên màn hình ngoài hoặc browser qua Wi-Fi; điện thoại làm trackpad và bàn phím.

[English](README.md) - [Kryvanta](https://github.com/Kryvanta)

> **Thử nghiệm.** Dùng virtual display qua Shizuku hoặc Root; độ tương thích tùy thiết bị và ROM.

| Desktop mode | Phone trackpad |
| --- | --- |
| ![Olyvexis desktop với các cửa sổ di chuyển được](docs/screenshots/desktop.jpg) | ![Olyvexis phone trackpad](docs/screenshots/phone-trackpad.jpg) |

## Tổng quan

- Cửa sổ virtual display đổi kích thước được, hỗ trợ workspaces và DPI riêng từng app.
- Xuất hình qua USB-C DisplayPort Alt Mode / HDMI, Wi-Fi Laptop Mode hoặc preview trên điện thoại.
- Tích hợp phone trackpad, bàn phím và tự động khóa chuột USB/Bluetooth.
- Chế độ Game đa điểm 5 ngón (`WASD`, xoay chuột, tay cầm Gamepad), profile JSON dùng chung Mirrovex, trình kéo thả sửa phím (`F2`) và tự ẩn taskbar khi mở toàn màn hình (bấm `Esc` để hiện lại).
- Hiện thông báo của điện thoại trên desktop, bấm vào để mở app.

## Cài đặt

Yêu cầu **Android 11+** và Shizuku (hoặc Root) để cấp quyền virtual display. Tải `Olyvexis-<version>.apk` tại [Releases](https://github.com/Kryvanta/Olyvexis/releases).

Build từ source (JDK 17+ và Android SDK 35):

```bash
git clone --recurse-submodules https://github.com/Kryvanta/Olyvexis.git && cd Olyvexis
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

[AGPL-3.0](LICENSE) - Kryvanta
