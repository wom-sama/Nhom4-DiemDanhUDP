# Theo một buổi 107 người từ đăng nhập đến mở lại sổ

Chạy .\journey\Run-Journey.ps1 từ thư mục gốc, trên Windows với JDK 21 trở lên. Dữ liệu đầu ra ghi vào build/run/journey. Toàn bộ người học và khóa đều do bộ thử tạo. Chỉ dùng 127.0.0.1, không kết nối trường. Hạn nghiệp vụ dùng đồng hồ thử. UDP, HTTPS, TLS, relay, mã QR ZXing và H2 đều được thực thi trong Java. Việc nhìn thẻ và đếm người được mô phỏng theo danh sách chuẩn.

## Danh sách thay đổi

[RosterTest](RosterTest.java) dùng hai người có tên ban đầu, một người bổ sung và một người ngoài. Trước khi sửa, lịch có thể hiện một buổi đang mở cho người mới có tên trong nguồn đề xuất. Một cập nhật chưa duyệt cũng có thể làm mất buổi của người đã được thêm thật. Kiểm tra trước sửa dừng ở [hai điều kiện này](evidence/before-fix.txt). Sau sửa, Book.memberships lấy tình trạng đã ghi của từng buổi trong học phần bằng một truy vấn có tham số. Campus dùng lịch gốc hoặc bản cập nhật của nguồn lịch cho buổi chưa mở, dùng danh sách đã duyệt cho buổi có sổ, kể cả khi đọc lại lịch sử. Người dạy khác không nhìn thấy sổ. Xem [15 kiểm tra](evidence/roster.txt).

## Bốn kịch bản tích hợp

[Journey](Journey.java) khởi tạo nguồn danh tính, lịch và trạm. [JourneyTest](JourneyTest.java) kiểm kết quả theo từng người. Hai giảng viên, 107 người của lớp và SV108 ngoài danh sách. Người dùng gọi API qua mạng nội bộ, gồm tài khoản đổi máy, đăng nhập, duyệt bổ sung SV107 vào danh sách 106 người, chiếu, kiểm QR, cấp ticket, ghi và đối chiếu.

Trong mỗi buổi, SV1 mất ACK đầu rồi gửi lại. SV2 dùng mã bốn số và /deliver qua HTTPS. SV106 có mặt, mất ba lượt gửi UDP tới server, vẫn liên lạc được trạm phòng. SV107 có biên nhận từ xa. Các tài khoản khác đủ hai tín hiệu. Dùng 12 luồng thực hiện các lượt, thời điểm cấp và ghi ở đây không dùng đo tốc độ.

| Buổi | Tình huống | Cần kiểm | SUPPORTED | Kết quả khác |
|---|---|---:|---:|---|
| [J401](evidence/J401.csv) | Hai lệch bù nhau | 5 | 102 | 3 DIRECT, 1 MANUAL, 1 ABSENT |
| [J402](evidence/J402.csv) | Thêm phản ánh sau khi phân loại | 6 | 101 | 4 DIRECT, 1 MANUAL, 1 ABSENT |
| [J403](evidence/J403.csv) | Trạm bị đánh dấu không tin cậy | 107 | 0 | 105 DIRECT, 1 MANUAL, 1 ABSENT |
| [J404](evidence/J404.csv) | Yêu cầu thẻ, SV107 có phản hồi trạm nhưng xuất trình thẻ của người khác | 5 | 102 | 3 DIRECT, 1 MANUAL, 1 ABSENT |

Ở J402, server từ chối lệnh gộp từ bản cũ, kiểm lại phiên bản, rồi giữ chốt cho tới khi xử lý xong dòng có phản ánh. Mỗi buổi đều thử lệnh gộp có một dòng sai sau một dòng đúng để xác nhận rollback. Hết bốn lượt, đóng Host và Book, tạo mới Auth, nạp lại danh bạ giả và lịch 106 người, mở lại H2, đăng nhập lại và đối chiếu 428 dòng lịch sử cá nhân. Cả bốn CSV cùng nội dung trước và sau mở lại. [103 kiểm tra](evidence/journey.txt) có mã mẫu ngẫu nhiên của lần lưu. Khi chạy lại, tên trong mẫu có thể đổi.

Đây là bốn bài thử chức năng riêng, không đưa vào mẫu 168, 60 hay 12. Các buổi J401–J404 khác với LAB105 trong slide, có chung tình huống gốc. Nếu cần so tình huống cho mượn cả máy lẫn thẻ, xem TAP6 của [Campus](../campus/README.md). Thử lại trong cùng JVM không mô phỏng mất điện, thiết bị thật hoặc người dùng thật.

[Tệp chênh lệch](evidence/pre-roster.diff) chỉ ra hai thay đổi giữa mã bàn giao và mã dùng trước khi thêm bước đối chiếu danh sách đã duyệt. Tệp chỉ để đọc. Các phép đo tốc độ và 292 kiểm tra của Campus giữ dữ liệu gốc.