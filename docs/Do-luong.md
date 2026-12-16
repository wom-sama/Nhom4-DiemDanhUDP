# Cách đọc phép đo

Dữ liệu gốc ở [evidence](../evidence). Ghi lại vào 15/12/2026, múi giờ UTC+7. LTM04 đặt đồng hồ nghiệp vụ riêng cho 14/12/2026 để tái hiện mốc cũ. Máy chủ dùng JDK 25.0.1, đích Java 21, H2 2.5.252, AES cho tệp và WRITE_DELAY=0. Heap JVM tối đa 192 MiB trong Run.ps1. Đây không phải lượng RAM tiến trình hoặc toàn máy.

## Gói tin và độ trễ

Mỗi máy khách có tài khoản, khóa thiết bị và check-in ticket riêng. Trình thử thực hiện đăng nhập và lấy ticket qua HTTPS trước, đồng bộ các luồng bằng CyclicBarrier rồi gửi qua DatagramSocket tới máy chủ thật trên loopback. Lặp lại chính gói đầu sau ACK cho 5 hoặc 10 sinh viên đầu mỗi lượt. Đếm số biên nhận, kiểm tra giờ gốc, gọi mẫu và chốt bằng quyết định giả lập. Tên LTM40 và LTM100 ứng với lượt làm nóng, đã loại khỏi thống kê thời gian.

| Chỉ số | 40 client | 100 client |
|---|---:|---:|
| Lượt đo | 5 | 3 |
| Yêu cầu đầu | 200 | 300 |
| Gửi lặp thêm | 25 | 30 |
| Số dòng đã ghi | 200 | 300 |
| Thời gian trung vị, µs | 40.995 | 124.334 |
| Phân vị 95, µs | 130.878 | 217.659 |
| Lớn nhất, µs | 139.434 | 263.926 |
| Phân vị 95 của gói lặp, µs | 135.295 | 260.918 |
| H2 lớn nhất tại mốc lấy mẫu, byte | 3.121.152 | 5.554.176 |
| H2 khi đóng, byte | 90.112 | 131.072 |

Trong bảng, dấu chấm tách nhóm nghìn. Đổi µs sang ms bằng cách chia 1.000. Phân vị lấy phần tử thứ ceil(q × n) sau khi sắp tăng dần toàn bộ yêu cầu đầu. Đo từ ngay trước send đến sau bước giải mã và kiểm tag ACK, làm tròn xuống micro giây. Loại thời gian HTTP, chuẩn bị khóa, cấp ticket, thao tác con người và lần lặp. Máy khách và máy chủ dùng chung máy. Bài này không chứng minh UDP nhanh hơn HTTPS. Tệp H2 đo sau mỗi lần chốt và khi đóng, gồm cả phiên làm nóng, không phải đỉnh dung lượng theo thời gian liên tục.

Dòng có biên nhận được ghi đúng một lần nhờ tuần tự hóa trên một kết nối và khóa ghép. Số liệu cơ sở dùng đường nhận tuần tự. Xem [thử tải riêng](../scale/README.md) về hàng đợi, gom giao dịch và chia lớp, cùng [hai tác vụ](../overlap/README.md) về xử lý bất đồng bộ. Chờ lâu sát hạn có thể ảnh hưởng quyết định, do mốc tính là lúc tiến trình bắt đầu xử lý.

## Mạng yếu và lỗi có chủ đích

| Kịch bản | Bộ chuyển tiếp cục bộ thực hiện | Kết quả cần có |
|---|---|---|
| CLEAR | Chuyển bình thường | RECORDED, 1 lần gửi |
| DROP_ACK | Bỏ phản hồi thứ nhất | ALREADY_RECORDED, 2 lần |
| DROP_CHECKIN | Bỏ yêu cầu thứ nhất | RECORDED, 2 lần nếu còn hạn |
| ACK_BLACKOUT | Bỏ toàn bộ phản hồi | Sau 3 lần, FOUND_HTTPS, 1 dòng |
| NO_UDP | Bỏ toàn bộ yêu cầu | Sau 3 lần, NEEDS_REVIEW, 0 dòng |
| JITTER | Thêm trễ cố định 130 ms đi và 230 ms về | RECORDED, 1 lần |
| BAD_ACK | Làm sai một byte phản hồi đầu trong bộ thử | Bỏ qua, nhận ALREADY_RECORDED lần hai |
| REORDER | Giữ ACK thứ nhất 1.450 ms, ACK thứ hai 670 ms sau khi nhận | ACK cũ hợp lệ tới sau lần gửi thứ hai, giữ 1 dòng |

REORDER kiểm tra phản hồi đến muộn khi đã có lượt gửi tiếp. Với thời điểm gửi lại khoảng 1 giây, phản hồi thứ nhất thường về **trước** ACK thứ hai. Trong phép đo riêng cho JVM, Check.reorder buộc bộ chuyển tiếp giữ ACK đầu, đưa ACK thứ hai ra trước rồi nhả ACK đầu sau 80 ms. Kiểm tra số 103 dùng socket đọc đủ hai bản tin, thấy mã 2 trước mã 1, cùng rid, cùng giờ, sổ chỉ có một dòng. Kiểm tra 104 chạy qua Client thực, chấp nhận ACK hợp lệ thứ hai trước. Hai kiểm tra này không tính vào 8 ca Android. Tránh gọi phép thử JITTER là phân bố trễ ngẫu nhiên.

Android thử 8 tình huống trong mỗi cấu hình trên một AVD API 30, 2 lõi và 1.536 MiB RAM. Dữ liệu gốc [mặc định](../evidence/android.csv) và [cấu hình EDGE](../evidence/android-edge.csv). Emulator báo 473.600 bit/s hai chiều và độ trễ đặt 80–180 ms nhưng CLEAR chỉ 16 ms ở cấu hình này. Tuyến 10.0.2.2 không chứng minh suy giảm từng ấy. Tín hiệu đáng tin là lần gửi, trạng thái và số dòng sau khi dùng bộ chuyển tiếp. Số liệu không đại diện sóng di động thực.

## Kiểm tra lại và kiểm soát dung lượng

- Mỗi lần chạy ghi đè tệp kết quả tạm cố định, giữ nguyên các CSV gốc. Không ghi nội dung gói hay khóa vào log. Tệp chứa khóa chứng thư do keytool tạo được xóa sau khi nạp.
- Mỗi batch tạo cơ sở thử riêng, đóng rồi dọn. Khi cần đo tiếp, ghi dung lượng ở cùng số phiên, cỡ lớp và chế độ chốt. Không coi 128 KiB cho bốn phiên là dự báo cho cả học kỳ.
- Xác nhận trạng thái sau khi cả HTTPS và UDP không truy cập được bằng Check.recovery. Thử lỗi ràng buộc ghi có kiểm soát, thu hồi ticket cũ và mở lại H2 có cùng bí mật. Không mô phỏng mất điện hoặc hỏng ổ thật.
- Để thử thực địa cần sự đồng ý và dữ liệu tối thiểu. Đề xuất so sánh trên cùng mạng, ghi đối chứng có mặt độc lập, tính tỉ lệ ghi sai, bỏ sót, trường hợp chưa rõ và thời gian giảng viên đối chiếu.

## Phép thử bổ sung ngày 16/12/2026

- [Ngưỡng danh sách và tải](../capacity/README.md) tách mặc định 100 khỏi cấu hình 150. Đo riêng thời gian gọi Client.send sau khi đã có check-in ticket. Phân biệt số người trên danh sách, thiết bị thật và số luồng cục bộ.
- [Đối chiếu FULL](../review/README.md) tính phần thân phản hồi và thời gian chạy từ lúc đọc bảng tới chốt sau khi đã chọn mẫu. Chỉ so hai chiến lược của client Nhóm 4.
- [Quản lý sau chốt](../management/README.md) dùng cả dữ liệu giả định B06 và hai đợt đã chốt bằng Book cho B08. Chỉ kiểm đúng sai theo quy tắc. Không tính số kiểm tra thành tỷ lệ giảm gian lận ngoài lớp.

