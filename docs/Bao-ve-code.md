# Lần theo một yêu cầu điểm danh

Từ [nhật ký rút gọn](../classroom/evidence/trace.csv), chọn một thao tác. Tìm trong tệp bằng tên hàm. Các đường dẫn HTTP dưới đây lược bỏ tiền tố `/v2`. Khi có biến `{sid}`, giá trị này đến từ server.

## 1. Ai quyết định buổi học và danh sách?

[LocalRoster.read](../src/main/java/ltm/LocalRoster.java) đọc tệp UTF-8 tin cậy có một cột `student`. Mỗi dòng là một tài khoản sinh viên đã cấp. Từ chối mã sai định dạng, danh sách trống, trùng, sai lớp hoặc trên 150 người. [RoutesTest](../src/test/java/ltm/RoutesTest.java) ghi và đọc một tệp tạm để minh họa. Không có HTTP API cho sinh viên tự thêm tên. Nếu chưa được cấp danh sách và phân công, giảng viên cần chuẩn bị dữ liệu trước khi mở.

[Campus.call](../src/main/java/ltm/Campus.java) kiểm lịch, giảng viên phụ trách và thời gian. `POST /campus/{sid}/open` mở buổi. `GET /sessions/{sid}/project` lấy QR và mã số. Màn hình chiếu cần gọi lại khi mã hết hạn. Sinh viên mở trang chính chỉ thấy thao tác quét hoặc nhập mã.

[JoinCodes.project và resolve](../src/main/java/ltm/JoinCodes.java) quản lý hai giá trị cùng trỏ tới một buổi trong một tiến trình. QR chứa 16 byte ngẫu nhiên mã hóa Base64URL. Sáu chữ số phục vụ nhập tay, giữ cả số 0 ở đầu. Mã đổi theo cửa sổ 30 giây tính từ lúc mở. Màn hình tải giữa cửa sổ có ít thời gian hơn. Mã cũ ngừng dùng ngay tại hạn. Backend tạm tránh cấp lại các chữ số đó thêm 120 giây trong cùng tiến trình. Khởi động lại sẽ mất bộ nhớ tạm. Không có cơ chế đồng bộ mã toàn cụm.

[Book.join và grant](../src/main/java/ltm/Book.java) nhận `POST /admit` gồm duy nhất `qr` hoặc `code`. Server kiểm mã, trạng thái, học phần, danh sách và tài khoản đã đăng nhập. Ba lần nhập sai trong 60 giây cho cùng tài khoản dẫn đến HTTP 429. Dùng IP làm khóa sẽ phạt nhầm người dùng chung hotspot. Mã đúng chỉ giúp tìm buổi. Server trả mã buổi, phòng, học phần, học kỳ, giờ theo lịch và thông tin xác thực cho lần gửi. Cấp ticket chưa tạo biên nhận.

Cập nhật danh sách từ nguồn đã kiểm qua `Campus.refresh`. Khi đang mở, `Book.refreshMemberships` thu hồi quyền của người bị rút, giữ giờ và ghi WITHDRAWN. Thêm người mới cần giảng viên xem chênh lệch và duyệt đúng digest. Không làm rỗng sổ đang mở, không tự phục hồi dòng đã rút hay thay đổi sổ đã chốt.

## 2. Access token khác check-in ticket ở đâu?

[Auth.login](../src/main/java/ltm/Auth.java) kiểm mật khẩu qua PBKDF2-HMAC-SHA256 và chữ ký ECDSA của khóa đăng nhập trên nonce dùng một lần, còn hạn tối đa 60 giây. Access token là chuỗi bí mật cho các yêu cầu HTTPS, có hạn 15 phút trong lab. Đăng nhập mới vô hiệu phiên cũ. Quyền giảng viên và học phần thuộc dữ liệu server.

Check-in ticket cấp qua HTTPS chỉ dùng cho một người trong một buổi, tối đa 10 giây và không qua hạn đóng. Nó mang Ticket ID, hai khóa đối xứng tách chiều gửi và nhận, cùng hạn dùng. Địa chỉ IP hay cổng nguồn có thể đổi mà không làm đổi danh tính. Ticket nằm trong RAM, gắn với phiên và Request ID đầu tiên hợp lệ. Không ghi khóa vào nhật ký.

## 3. Gói nào đi đâu?

[Client.post, send, recover](../src/main/java/ltm/Client.java) gọi HTTP/1.1 qua TLS 1.3 trên TCP. TLS kiểm chứng thư server và bảo vệ kênh. Gói UDP gửi riêng tới cổng do server mở. TLS của đường HTTPS không bao bọc datagram này.

[Wire.seal và open](../src/main/java/ltm/Wire.java) dùng AES-256-GCM. CHECKIN dài 62 byte gồm 1 phiên bản, 1 loại, 16 Ticket ID, 12 IV, 16 Request ID đã mã hóa và 16 tag. ACK dài 71 byte, có thêm 1 trạng thái và 8 giờ server. Header UDP thêm 8 byte ngoài payload. Khi gửi lại, client giữ nguyên ciphertext. Khi mã hóa bản tin mới phải dùng IV mới cho khóa đó.

[Host](../src/main/java/ltm/Host.java) nhận datagram trên một luồng và đưa vào hàng đợi giới hạn 4.096 gói. Luồng ghi lấy tối đa 32 gói đã sẵn sàng. [Book.group, authenticate và record](../src/main/java/ltm/Book.java) kiểm khóa, hạn, phiên và Request ID rồi ghi H2. Khóa chính ghép buổi với sinh viên ngăn ghi trùng. COMMIT xác nhận ghi bền vững theo cấu hình H2. Lỗi ghi làm hủy lô và không trả ACK thành công. `ALREADY_RECORDED` giữ giờ ban đầu. ACK của TCP chỉ báo tình trạng nhận byte, còn ACK của ứng dụng mang kết quả xử lý. Chỉ hai trạng thái RECORDED và ALREADY_RECORDED khẳng định có biên nhận.

Client thử tối đa ba lần, chờ 1, 2 rồi 4 giây cộng ngẫu nhiên 0–100 ms nếu còn đủ hạn. Không có ACK hợp lệ thì tra `GET /sessions/{sid}/me`. Nếu chưa ghi, buổi còn mở và đủ thời gian, `POST /sessions/{sid}/deliver` chuyển chính gói cũ qua HTTPS. Server kiểm cùng ticket. Không có đường liên lạc thì hiển thị UNCERTAIN, tra lại khi có mạng. Thời gian trên điện thoại không được dùng để ghi bù.

## 4. Ai ký? Ai chốt?

[Classroom.prove](../src/main/java/ltm/Classroom.java) nhận `/probe` sau khi có biên nhận. Nonce ngẫu nhiên có hạn tối đa 15 giây, ràng buộc phiên, người, buổi, giờ gốc và hạn. [KeyActivity](../classroom/mobile/KeyActivity.java) dùng khóa ký riêng trong Android Keystore kèm BiometricPrompt. Dữ liệu sinh trắc ở lại máy. `POST /confirm` gửi nonce và chữ ký. Server kiểm lại hạn và trạng thái bên trong phần đồng bộ sau khi kiểm chữ ký. Nếu mất phản hồi, gọi `GET /detail` và đối chiếu đúng giờ biên nhận.

[Book.confirmSigned](../src/main/java/ltm/Book.java) ghi SIGNED nếu đủ điều kiện. Chữ ký sau hơn 90 giây kể từ giờ nhận, hai cửa sổ điểm danh giao nhau tại hai phòng khác nhau, thay thiết bị theo quy trình tin cậy hoặc phản ánh có thể đưa một người vào PENDING. Hai phòng ở đây là **phòng theo lịch**, không có đo vị trí. Sổ đã FINAL được giữ nguyên. Những ngưỡng thời gian là lựa chọn của bản thử.

[Book.review và approve](../src/main/java/ltm/Book.java) phân biệt ba nhóm trong REVIEW. Giảng viên có thể mở một khoảng ký bổ sung 60 giây trong 120 giây đầu sau đóng cho biên nhận đã ghi. Thiếu chữ ký do lỗi diện rộng thì chờ khôi phục. Không có giờ thì giữ NO_RECORD. Chỉ xử lý riêng người có phản ánh hoặc bằng chứng cần đối chiếu. Chưa đủ căn cứ thì hoãn chốt.

- DIRECT khi giảng viên xác nhận trực tiếp và đã có biên nhận. MANUAL khi gặp trực tiếp nhưng chưa có giờ trên server.
- PARTIAL khi giảng viên xác nhận có học một phần buổi. ABSENT hoặc EXCUSED khi có căn cứ vắng hoặc đã chấp thuận nghỉ. Mỗi quyết định cần lý do.
- `POST /finalize` yêu cầu đúng người phụ trách, đúng buổi, phiên bản sổ hiện tại và số dòng đã ký được chấp nhận. Mọi dòng còn chờ đều chặn chốt. Chỉ giờ này SIGNED chuyển sang ACCEPTED. Trong thống kê, ACCEPTED tách riêng khỏi số người giảng viên trực tiếp xác nhận.

## 5. Câu phản biện khó

**Một người ở nhà nhận được QR rồi ký ngay, server biết bằng cách nào?** Nếu không có thông tin độc lập, server không phân biệt được. [EvidenceTest](../src/test/java/ltm/EvidenceTest.java) minh họa bốn lần duyệt nhầm trong tám tình huống cố ý dựng. [FrameTest](../src/test/java/ltm/FrameTest.java) thử hai hình liên tiếp. Chặn được một ảnh tĩnh nhưng vẫn lọt chuyển tiếp trực tiếp. Cả hai đường mạng dùng chung IP cũng không chứng minh hai sinh viên đang ở cùng phòng.

**Có cần gọi cả lớp?** Không có lệnh bắt buộc kiểm lại toàn bộ khi một người gặp lỗi. Khi chứng cứ thiếu hàng loạt, giảng viên hoãn chốt. Không thể hứa luôn giải quyết được mọi người với ít thao tác trong một đợt mất mạng kéo dài.

**Có chạy Internet thật chưa?** [Host](../src/main/java/ltm/Host.java) lắng nghe ở 127.0.0.1, APK thử qua 10.0.2.2. Dữ liệu mạng Android Emulator chỉ đại diện môi trường ảo. Cần dịch vụ HTTPS/UDP có thể truy cập, tài khoản và quy trình đổi máy tin cậy, chính sách quyền riêng tư, sao lưu và triển khai thử có phép trước khi sử dụng thật.
