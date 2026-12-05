# Olyvexis

Olyvexis tạo desktop với các cửa sổ có thể di chuyển trên màn hình ngoài hoặc trong trình duyệt qua Wi-Fi. Điện thoại dùng làm trackpad và bàn phím.

[English](README.md)

## Yêu cầu và tương thích

- Cần Android 11+ và [Shizuku](https://shizuku.rikka.app/).
- Xuất hình qua cáp cần cổng USB-C hỗ trợ DisplayPort Alt Mode và cáp hoặc bộ chuyển phù hợp. Nên dùng USB 3.0 trở lên, nhưng hỗ trợ dữ liệu USB 3.0 không đảm bảo xuất hình. Nếu thiếu DisplayPort Alt Mode, máy có thể không xuất hình qua cáp. Hãy tắt chế độ desktop của hãng trước khi kết nối.
- Chế độ trình duyệt qua Wi-Fi cần trình duyệt cùng mạng. Không cần USB-C DisplayPort Alt Mode hoặc USB 3.0.
- Một số máy Xiaomi và máy chạy HyperOS có thể thiếu tính năng. Kết quả phụ thuộc vào mẫu máy, phiên bản Android, HyperOS và hạn chế của hãng. Hãy kiểm tra trước khi mua phụ kiện hoặc nối cáp. Cấu hình có kết quả thử nghiệm đạt là **đã kiểm chứng**; cấu hình chưa thử là **chưa thử nghiệm**, không mặc nhiên là không hỗ trợ. Chỉ ghi **không hỗ trợ** khi có giới hạn đã xác nhận trên cấu hình cụ thể.

### Phiên thử đã ghi nhận

| Ngày | Điện thoại và bản build | Trình duyệt và kết nối | Kết quả quan sát | Chưa thử |
| --- | --- | --- | --- | --- |
| 2026-12-05 | Galaxy Z Flip5 (SM-F731B), Android 15 (`F731BXXS5EYI1-onigiri-3e74309`), bản Olyvexis 0.2.4 vào thẳng LAN kiểm thử độc lập | Máy khách macOS qua Wi-Fi LAN (`192.168.1.242`), HTTP/WS (`:8765`) và HTTPS/WSS (`:8766`) | WS và WSS kết nối thẳng không cần mã ghép nối, nhận `hello` `1920x1080` và khung video H.264, nhận thao tác nhập; giao diện điện thoại hiện cảnh báo truy cập LAN và số người đang xem; hai máy xem đồng thời hoạt động độc lập; handshake thứ 9 và socket thứ 17 đồng thời bị từ chối; 8 handshake treo hết hạn và đóng sau ~4,5 giây, sau đó máy khách hợp lệ kết nối bình thường. | Ghi bị treo, chu kỳ dừng/phát lại trên UI, màn hình có dây, trình duyệt điện thoại/TV và ROM khác. |
| 2026-12-05 | Galaxy Z Flip5 (SM-F731B), Android 15, bản Olyvexis 0.2.4 kiểm thử độc lập (trước thay đổi vào thẳng LAN) | Chrome 138 trên macOS 15.8.1, Wi-Fi LAN, HTTPS/WSS | Trình duyệt hiển thị desktop 1920x1080 trực tiếp bằng WebCodecs; HTTP và HTTPS trả trang; bốn mã sai bị từ chối, lần thứ năm bị giới hạn; handshake thứ chín đồng thời bị ngắt. | Đã được thay thế bởi bản vào thẳng LAN ở trên. |

Nội dung app cá nhân xuất hiện trong phiên trình duyệt nên không lưu hoặc công bố ảnh chụp của lần thử này.

## Kết nối

1. Bật Shizuku và cấp quyền cho Olyvexis.
2. Cắm màn hình ngoài tương thích, hoặc bấm **Laptop** để dùng trình duyệt.
3. Với chế độ trình duyệt, mở địa chỉ đang hiển thị. Không cần mã ghép nối.

Bất kỳ ai truy cập được địa chỉ trong LAN cũng có thể xem và điều khiển desktop khi đang phát. Hãy dừng phát khi dùng xong. Chế độ HTTP dự phòng cho trình duyệt TV không mã hóa hình ảnh desktop hoặc thao tác điều khiển; chỉ dùng trên mạng đáng tin cậy.

Nếu trình duyệt không kết nối, kiểm tra Shizuku đang chạy, điện thoại và trình duyệt cùng mạng, và địa chỉ đang hiển thị là địa chỉ mới nhất. Khởi động lại phiên phát và tải lại trang nếu kết nối đã dừng. Nếu cắm cáp không có hình, kiểm tra DisplayPort Alt Mode rồi thử chế độ trình duyệt Wi-Fi để phân biệt lỗi cáp với lỗi thiết lập app.

## Build từ mã nguồn

Cần JDK 17 hoặc 21 và Android SDK platform 35.

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

[AGPL-3.0](LICENSE) - Kryvanta
