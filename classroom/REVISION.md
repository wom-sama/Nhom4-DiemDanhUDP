# Cách đọc dữ liệu cũ

Luồng hiện hành dùng [ONLINE](README.md) và [bằng chứng hiện hành](evidence/online). Bên dưới là đối chứng ở phiên bản trước. Các thành phần định vị Wi-Fi, lấy mẫu, FULL và ASSISTED không chạy trong ONLINE. [Mã tại lần thử định vị](https://github.com/wom-sama/Nhom4-DiemDanhUDP/tree/16d959ed7b76dc0af6be50f63c67d510714686f6) giúp đọc lại đúng triển khai cũ.

## Phân biệt các loạt thử

**Ca cần giải quyết.** Ở [bản trước](https://github.com/wom-sama/Nhom4-DiemDanhUDP/tree/edb130bc025a58b3a760deb2c8184639fe2b1729), CTRL22 có một máy ở phòng bên. Kết nối AP được ký đúng nhưng ánh xạ địa điểm sai. [Bảng trước](evidence/revision/replay.csv) cho thấy một ca chốt nhầm. [Bảng hiện tại](evidence/replay.csv) giữ nhãn và đầu vào cũ, bổ sung vùng đo từ nguồn giả lập có khóa khác. Kết quả là một người cần đối chiếu, 99 lượt qua. Khi vùng đo thứ hai cũng báo sai, [BOTH_WRONG](evidence/zone-sockets.csv) vẫn có một ca bị nhận nhầm. CTRL23 vẫn lọt khi sinh trắc đã được chia sẻ từ trước.

## Dữ liệu nào đã chạy?

- [Năm mức sai số](evidence/zone-grid.csv) giữ nguyên 100 tâm ghế qua mỗi mức. Thay bán kính từ 40 đến 500 cm cho thấy tại sao không được giả định mọi vị trí trong phòng đều tự qua.
- [Bộ ca qua socket](evidence/zone-sockets.csv) kiểm 600 lượt trong sáu buổi, gồm sự cố toàn nguồn. Các client trong bài này thực hiện lần lượt. Thử đọc sổ khi bỏ phản hồi xác nhận và khi đối chiếu sai giờ xem ở [ZoneSocketTest](../src/test/java/ltm/ZoneSocketTest.java).
- [Tám lớp qua ba loạt](evidence/roundtrip.csv) là cùng 794 đầu vào. Trong REVIEW, thêm 60 giây cho người đã có giờ giúp 24 trên 32 dòng tự hoàn tất. Tám lượt còn lại cần giảng viên xử lý.
- [Loạt A](evidence/zone-load.csv) làm căn cứ cho phần dưới của slide 26. [Loạt B](evidence/zone-repeat.csv) kiểm lại sau khi thêm chỉ dẫn cho phản hồi chờ, tra cứu kết quả và tách riêng ca đánh dấu REVIEW khỏi retry. Mỗi loạt có 24 lần chạy, 150.900 lượt, mở lại H2 trước khi đối chiếu. Xem [hướng dẫn chạy lại](README.md).

### Một máy, bốn Host, nguồn trễ thêm 80 ms

| Cấu hình | Đủ căn cứ ở A | Đủ căn cứ ở B | p95 phản hồi cuối A / B |
|---|---:|---:|---:|
| WAIT80 | 6.473 / 30.000 | 6.803 / 30.000 | 20,53 / 20,67 giây |
| PACED80 | 29.965 / 30.000 | 29.996 / 30.000 | 59,49 / 59,48 giây |
| RETRY80 | 30.000 / 30.000 | 30.000 / 30.000 | 59,50 / 59,48 giây |

p95 ở đây là trung vị của ba p95, có tính phản hồi lỗi. Trong RETRY80, 5 lượt ở A và 4 lượt ở B cần thêm một lần gửi cùng bằng chứng. Số này không phải số người của PACED80 được “cứu”. Dữ liệu thời gian phụ thuộc tải nền. Bài thử không bao gồm đăng nhập, chạm cảm biến và đo sóng thật. Chưa có kết quả đối chứng tại lớp với e-HUTECH.

## Tìm hồ sơ cũ

Mã ứng dụng hiện ở `src/main/java/ltm`. Kịch bản có hậu tố Test, bộ tạo dữ liệu và client thử ở `src/test/java/ltm`. Hai tệp đối chứng gốc ở `src/test/resources`. Tài liệu có đường dẫn `src/ltm`, `campus` hoặc `classroom/*.java` trước lần sắp xếp này có thể tra trong [cây tệp edb130b](https://github.com/wom-sama/Nhom4-DiemDanhUDP/tree/edb130bc025a58b3a760deb2c8184639fe2b1729). Lịch sử cũ vẫn giữ cả các thử nghiệm đã ngừng dùng. Luồng CLASS hiện tại không yêu cầu trạm phòng hoặc người kiểm duyệt.
