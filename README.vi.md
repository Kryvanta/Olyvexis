# Olyvexis

Olyvexis tạo desktop với các cửa sổ có thể di chuyển trên màn hình ngoài hoặc trong trình duyệt qua Wi-Fi. Điện thoại dùng làm trackpad và bàn phím.

[English](README.md)

| Chế độ desktop | Trackpad trên điện thoại |
| --- | --- |
| ![Olyvexis desktop với cửa sổ và widget](docs/screenshots/desktop.jpg) | ![Màn hình điều khiển trackpad của Olyvexis](docs/screenshots/phone-trackpad.jpg) |

## Yêu cầu và tương thích

- Cần Android 11+ và [Shizuku](https://shizuku.rikka.app/).
- **Xuất hình qua cáp**: cần cổng USB-C hỗ trợ DisplayPort Alt Mode và cáp hoặc bộ chuyển phù hợp. Hỗ trợ dữ liệu USB 3.0 không đảm bảo xuất hình. Hãy tắt chế độ desktop của hãng (Samsung DeX, Honor PC mode) trước khi cắm cáp.
- **Trình duyệt qua Wi-Fi (chế độ Laptop)**: chỉ cần trình duyệt cùng mạng Wi-Fi; không cần DisplayPort Alt Mode hay USB 3.0.
- **Lưu ý theo máy**: một số máy Xiaomi và máy chạy HyperOS có thể hạn chế màn hình ảo hoặc quyền nền. Kết quả phụ thuộc vào mẫu máy, phiên bản Android và firmware của hãng.

## Thiết lập lần đầu

### 1. Bật Shizuku (không root, không cần máy tính)

1. Cài [Shizuku](https://shizuku.rikka.app/) và bật Tùy chọn nhà phát triển (`Cài đặt > Giới thiệu về điện thoại`, chạm 7 lần vào Số hiệu bản dựng).
2. Kết nối Wi-Fi, bật **Gỡ lỗi không dây** trong Tùy chọn nhà phát triển, rồi mở Shizuku.
3. Chọn **Ghép nối** trong Shizuku, chọn **Ghép nối thiết bị bằng mã ghép nối** trong Gỡ lỗi không dây và nhập mã 6 số vào thông báo của Shizuku.
4. Bấm **Bắt đầu** trong Shizuku, sau đó mở Olyvexis và cấp quyền. Lưu ý: sau mỗi lần khởi động lại máy, cần mở Shizuku và bấm **Bắt đầu** lại.

### 2. Kết nối màn hình hoặc trình duyệt

1. Cắm màn hình ngoài tương thích qua USB-C/HDMI, hoặc bấm **Laptop** để dùng trình duyệt.
2. Với chế độ trình duyệt, mở địa chỉ `https://` đang hiển thị trên cùng Wi-Fi (không cần mã ghép nối).
3. Lần đầu truy cập qua HTTPS, trình duyệt sẽ hiện cảnh báo chứng chỉ tự ký: chọn **Nâng cao** rồi tiếp tục để vào desktop. Chỉ dùng HTTP dự phòng cho trình duyệt TV trên mạng đáng tin cậy.

Bất kỳ ai truy cập được địa chỉ trong LAN cũng có thể xem và điều khiển desktop khi đang phát. Hãy dừng phát khi dùng xong. Chế độ HTTP dự phòng cho trình duyệt TV không mã hóa hình ảnh desktop hoặc thao tác điều khiển; chỉ dùng trên mạng đáng tin cậy.

Nếu trình duyệt không kết nối, kiểm tra Shizuku đang chạy, điện thoại và trình duyệt cùng mạng, và địa chỉ đang hiển thị là địa chỉ mới nhất. Khởi động lại phiên phát và tải lại trang nếu kết nối đã dừng. Nếu cắm cáp không có hình, kiểm tra DisplayPort Alt Mode rồi thử chế độ trình duyệt Wi-Fi để phân biệt lỗi cáp với lỗi thiết lập app.

## Build từ mã nguồn

Cần JDK 17 hoặc 21 và Android SDK platform 35.

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

[AGPL-3.0](LICENSE) - Kryvanta
