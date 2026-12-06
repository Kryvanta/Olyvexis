# Olyvexis

[![Android 11+](https://img.shields.io/badge/Android-11%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](#cài-đặt)
[![Release](https://img.shields.io/github/v/release/Kryvanta/Olyvexis?style=flat-square)](https://github.com/Kryvanta/Olyvexis/releases)
[![License](https://img.shields.io/badge/License-AGPL--3.0-8B5CF6?style=flat-square)](LICENSE)

**Chế độ desktop cho điện thoại Android.** Olyvexis tạo desktop với các cửa sổ có thể di chuyển trên màn hình ngoài hoặc trong trình duyệt qua Wi-Fi, trong khi điện thoại đóng vai trò trackpad và bàn phím.

[English](README.md) - Phát triển bởi [Kryvanta](https://github.com/Kryvanta) - Xem thêm: [iDesk](https://github.com/Kryvanta/iDesk), [Mirrovex](https://github.com/Kryvanta/Mirrovex), [Trilith](https://github.com/Kryvanta/Trilith)

> **Thử nghiệm.** Olyvexis dựa vào [Shizuku](https://shizuku.rikka.app/) và màn hình ảo của Android không cần root, nên mức tương thích phụ thuộc mẫu máy, ROM và phiên bản Android.

| Chế độ desktop | Trackpad trên điện thoại |
| --- | --- |
| ![Olyvexis desktop với cửa sổ và widget](docs/screenshots/desktop.jpg) | ![Màn hình điều khiển trackpad của Olyvexis](docs/screenshots/phone-trackpad.jpg) |

## Tính năng

- **Màn hình ảo cho từng cửa sổ**: mở app Android trong các cửa sổ di chuyển và đổi kích thước qua Shizuku, hỗ trợ tải lại khung, chuyển tỷ lệ cửa sổ và mức DPI riêng theo từng app (85% / 100% / 125%).
- **Không gian làm việc & bố cục**: 4 không gian làm việc (`Meta + 1..4` để chuyển, `Meta + Shift + 1..4` để chuyển cửa sổ, hoặc bấm trên thanh tác vụ) và lưu sẵn bố cục nhiều cửa sổ để mở nhanh từ Cài đặt hoặc Spotlight.
- **Chế độ xuất hình**: xuất qua cáp USB-C DisplayPort Alt Mode / HDMI, mở desktop trên trình duyệt laptop hoặc TV qua Wi-Fi (hỗ trợ mã QR và mDNS), hoặc xem trực tiếp trên điện thoại.
- **Laptop Mode 2.0**: đồng bộ clipboard hai chiều giữa trình duyệt và điện thoại, kéo thả tải lên/tải về tệp qua LAN (`Download/Olyvexis`), cùng nút Quay lại và Tìm kiếm nhanh ngay trên HUD trình duyệt.
- **Công cụ desktop**: thanh tác vụ, khay ứng dụng, widget, lịch sử clipboard, cửa sổ Cài đặt kéo thả được, mức thu phóng hiển thị và phím tắt.
- **Điều khiển trên điện thoại**: trackpad đa điểm, bật/tắt bàn phím trên màn hình, bảng điều khiển Wi-Fi và mục Cài đặt kèm tùy chỉnh phím tắt.
- **Cập nhật trong app**: kiểm tra bản mới trên GitHub Releases ngay trong Cài đặt.

## Yêu cầu và tương thích

- Cần Android 11+ và [Shizuku](https://shizuku.rikka.app/).
- **Xuất hình qua cáp**: cần cổng USB-C hỗ trợ DisplayPort Alt Mode và cáp hoặc bộ chuyển phù hợp. Hỗ trợ dữ liệu USB 3.0 không đảm bảo xuất hình. Hãy tắt chế độ desktop của hãng (Samsung DeX, Honor PC mode) trước khi cắm cáp.
- **Trình duyệt qua Wi-Fi (chế độ Laptop)**: chỉ cần trình duyệt cùng mạng Wi-Fi; không cần DisplayPort Alt Mode hay USB 3.0.
- **Lưu ý theo máy**: một số máy Xiaomi và máy chạy HyperOS có thể hạn chế màn hình ảo hoặc quyền nền. Kết quả phụ thuộc vào mẫu máy, phiên bản Android và firmware của hãng.

## Thiết lập lần đầu

### 1. Bật Shizuku (không root qua Gỡ lỗi không dây hoặc 1 chạm bằng Root)

1. Cài [Shizuku](https://shizuku.rikka.app/) và bật Tùy chọn nhà phát triển (`Cài đặt > Giới thiệu về điện thoại`, chạm 7 lần vào **Số hiệu bản dựng**).
2. Kết nối Wi-Fi, bật **Gỡ lỗi không dây** trong Tùy chọn nhà phát triển, rồi mở Shizuku.
3. Chọn **Ghép nối** trong Shizuku, chọn **Ghép nối thiết bị bằng mã ghép nối** trong Gỡ lỗi không dây và nhập mã 6 số vào thông báo của Shizuku.
4. Bấm **Bắt đầu** trong Shizuku, sau đó mở Olyvexis và cấp quyền. Sau mỗi lần khởi động lại máy, cần mở Shizuku và bấm **Bắt đầu** lại.
5. **Tùy chọn Root**: Trên máy đã root bằng KernelSU hoặc Magisk, có thể bấm **Khởi chạy Shizuku bằng Root** ngay trong hướng dẫn của Olyvexis. `ShellContext` tự động tương thích cả UID 2000 (`com.android.shell`) và UID 0 (`android`). Trên máy Xiaomi / HyperOS, mục **Cài đặt > Mở khóa xuất màn hình ngoài (HyperOS / Root)** giúp bật `persist.security.adbinput`, cờ desktop/freeform, bỏ khóa xoay và fallback `am start --display` bằng Root (lưu ý cổng USB 2.0 không có DP Alt Mode vẫn cần chế độ Laptop hoặc bộ chuyển DisplayLink).

### 2. Kết nối màn hình hoặc trình duyệt

1. Cắm màn hình ngoài tương thích qua USB-C / HDMI, hoặc bấm **Laptop** để dùng trình duyệt.
2. Với chế độ trình duyệt, mở địa chỉ `https://` đang hiển thị trên cùng Wi-Fi (không cần mã ghép nối).
3. Lần đầu truy cập qua HTTPS, trình duyệt sẽ hiện cảnh báo chứng chỉ tự ký: chọn **Nâng cao** rồi tiếp tục để vào desktop. Chỉ dùng HTTP dự phòng cho trình duyệt TV trên mạng đáng tin cậy.

Bất kỳ ai truy cập được địa chỉ trong LAN cũng có thể xem và điều khiển desktop khi đang phát. Hãy dừng phát khi dùng xong. Chế độ HTTP dự phòng cho trình duyệt TV không mã hóa hình ảnh desktop hoặc thao tác điều khiển; chỉ dùng trên mạng đáng tin cậy.

Nếu trình duyệt không kết nối, kiểm tra Shizuku đang chạy, điện thoại và trình duyệt cùng mạng, và địa chỉ đang hiển thị là địa chỉ mới nhất. Khởi động lại phiên phát và tải lại trang nếu kết nối đã dừng. Nếu cắm cáp không có hình, kiểm tra DisplayPort Alt Mode rồi thử chế độ trình duyệt Wi-Fi để phân biệt lỗi cáp với lỗi thiết lập app.

## Cài đặt

Tải `Olyvexis-<phiên bản>.apk` tại [Releases](https://github.com/Kryvanta/Olyvexis/releases) và cài lên thiết bị Android 11+.

Build từ mã nguồn (JDK 17 hoặc 21 và Android SDK platform 35):

```bash
git clone https://github.com/Kryvanta/Olyvexis.git && cd Olyvexis
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Phát triển

| Thư mục | Vai trò |
| --- | --- |
| `app/.../desktop/` | Quản lý cửa sổ, thanh tác vụ, widget, cửa sổ Cài đặt và giao diện desktop |
| `app/.../display/` | Vòng đời màn hình ảo và nhận diện màn hình ngoài có dây |
| `app/.../input/` | Chuyển chạm sang chuột, nhập liệu từ trình duyệt và thiết bị rời |
| `app/.../stream/` | Máy chủ HTTPS / WebSocket, truyền tệp LAN, tạo mã QR và quảng bá mDNS |
| `app/.../shizuku/` | Dịch vụ shell đặc quyền, ép kích thước cửa sổ và phục hồi điều hướng |
| `app/.../onboarding/` | Hướng dẫn thiết lập Shizuku lần đầu |
| `app/.../ui/` | Màn hình trackpad trên điện thoại, bảng cài đặt và giao diện |
| `app/.../update/` | Ghi nhận lỗi và kiểm tra cập nhật |

```bash
./gradlew assembleDebug lintDebug
```

- Đẩy tag `v*` (ví dụ `v0.3.0`) để GitHub Actions tự build và phát hành APK đã ký.

[AGPL-3.0](LICENSE) - Kryvanta - Olyvexis không liên quan tới Google, Shizuku hay nhà sản xuất thiết bị nào.
