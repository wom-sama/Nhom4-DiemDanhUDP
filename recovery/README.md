# Khi mạng trở lại và khi hai sai lệch bù nhau

Phép thử độc lập về khôi phục và hai sai lệch ở slide 20–21, 25–26. Mục đích là tìm cách giảm số lần phải chuyển sang FULL do sự cố kết nối, đồng thời thấy những trường hợp buộc phải giữ FULL. Không hạ mức xác minh của một lớp đã yêu cầu kiểm toàn bộ. Chương trình không tương tác với HUTECH.

~~~powershell
.\recovery\Run-Recovery.ps1
~~~

Lệnh dùng JDK 21 trở lên từ thư mục gốc. Chỉ đọc kết quả mới trong build/run/recovery khi lệnh kết thúc thành công và có PASS 108 recovery. [Kết quả gốc](evidence/paths.csv) và [kiểm tra](evidence/checks.txt) được bảo lưu. Với mỗi mã bên dưới có một tệp CSV riêng.

## Thiết kế

- [RecoveryPlan](RecoveryPlan.java) là hàm tư vấn cho client sau lượt gửi ban đầu. [RecoveryCheck](RecoveryCheck.java) gọi các API hiện có. Chưa tích hợp vào ứng dụng có giao diện. Không thêm endpoint, không sửa Book hoặc quyền của người gọi.
- 107 tài khoản giả trong một lớp, cấu hình 150. Mỗi phiên mở 60 giây theo đồng hồ thử. Mỗi lượt dùng HTTPS, UDP, Auth, Book và H2 thật trên một máy. Relay chỉ mô phỏng lỗi trên loopback. Cả sáu lần đều có 106 tài khoản đầu gửi thành công. Chỉ SV107 gặp sự cố. Dữ liệu một lớp độc lập với lớp khác.
- Bước đầu dùng cùng một gói tối đa ba lần. Không có ACK hợp lệ thì đọc GET /me. Nếu có giờ, dừng. Nếu cả hai kênh lỗi hoặc sai tài khoản, yêu cầu tra cứu lại. Nếu server đã ngừng nhận, chuyển sang xem kết quả hoặc đối chiếu.
- Riêng C107R và C107F, khi mạng trở lại, đọc lại đúng người và đúng buổi. Phải còn OPEN, chưa có giờ, ticket trước đã hết hạn. Cho người học chủ động bắt đầu tối đa một lượt mới trong luồng gợi ý. Lấy mã đang chiếu rồi xin check-in ticket mới. Server xét lại đầy đủ điều kiện như mọi lượt khác. Ticket cũ, mã cũ và đồng hồ máy cá nhân không thể gia hạn buổi. Giới hạn một lượt gợi ý thuộc client thử nghiệm. Giới hạn server vẫn là năm lần thử mã trong 60 giây cho mỗi người trong một phiên.
- Giây 8, 31 và 60 là mốc điều khiển của bài thử. Giây 31 cho phép kiểm tra mã lớp mới sau một lần đổi mã, không buộc người dùng chờ 31 giây trong thiết kế. Đồng hồ không phản ánh tốc độ thao tác của giảng viên. Xác minh người và thẻ được mô phỏng theo danh sách chuẩn đã định trước.

## Kết quả

| Phiên | Tình huống | Biên nhận, đếm thật theo kịch bản | Chế độ cuối | Quyết định, dòng còn chưa kiểm |
|---|---|---|---|---|
| [C107L](evidence/C107L.csv) | Mất cả ba gói, hết buổi chưa ghi | 106, 107 | FULL | 107, 0 |
| [C107R](evidence/C107R.csv) | Kết nối lại, lượt mới ghi ở giây 31 | 107, 107 | SAMPLE | 21, 86 |
| [C107F](evidence/C107F.csv) | Như C107R, ban đầu yêu cầu FULL | 107, 107 | FULL | 107, 0 |
| [C107X](evidence/C107X.csv) | Một người có giờ nhưng vắng, một người có mặt thiếu giờ | 106, 106 | SAMPLE sang FULL | 107, 0 |
| [C107A](evidence/C107A.csv) | Mất mọi ACK, còn giờ khi tra HTTPS | 107, 107 | SAMPLE | 21, 86 |
| [C107C](evidence/C107C.csv) | GV đóng sớm sau lần đọc, cấp ticket bị 409 | 106, 107 | FULL | 107, 0 |

Ở C107X, SV107 chủ động đề nghị sau khi buổi đóng. Thử chốt sớm bị chặn. Sau xác minh MANUAL, server buộc FULL. Có 105 VERIFIED, SV106 ABSENT vẫn giữ giờ nhận, SV107 MANUAL vẫn trống giờ. Không có cơ chế tự biết SV106 vắng. Nếu người thiếu không phản ánh và mẫu bỏ sót, hai tổng bằng nhau có thể che khuất tình huống. Cờ PENDING được kiểm riêng tại dòng 102 của bộ kiểm lõi.

Chọn mẫu ngẫu nhiên nên danh tính người được gọi, kể cả kết luận của SV107 trong C107R hoặc C107A, có thể đổi giữa các lần chạy. Với 106 biên nhận trong C107X, chỉ gọi 21 thì xác suất chọn trúng đúng một người vắng có giờ là 21/106 nếu không có thông tin bổ sung. Ở một ví dụ riêng với 107 biên nhận và đúng một người vắng có giờ, xác suất đó là 21/107. Có giờ vẫn chưa đủ để kết luận đã xác minh.

## Cách diễn giải

C107L và C107R minh họa khối lượng công việc bắt buộc ở hai trạng thái mạng khác nhau. Không lấy chênh lệch 86 quyết định làm mức tiết kiệm trung bình hay bằng chứng rằng một cách chấm người tốt hơn. Không coi 86 UNCHECKED là có mặt hoặc vắng. Nếu cần quyết định cho mọi người, phải chọn FULL ngay từ khi mở. C107F cho thấy số quyết định vẫn là 107. Đo riêng thời gian người thật, số sai, số bỏ sót và số chưa kết luận trước khi đề xuất dùng trên lớp.
