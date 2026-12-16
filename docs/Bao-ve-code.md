# Bảo vệ phần Java trong một lượt điểm danh

Bắt đầu bằng `.\Chay-demo.cmd`. Chọn một dòng CHECKIN, cho xem ACK bị bỏ, rồi so giờ sau khi nhận lại. Mục tiêu là chỉ ra **hàm nào quyết định dữ liệu được lưu và hàm nào quyết định có cần giảng viên xử lý**. Mỗi liên kết dưới đây mở đúng đoạn mã của bản đang đọc.

## 1. Chạy từ đâu? Tại sao có nhiều tệp?

[Chay-demo.cmd](../Chay-demo.cmd) gọi [Run-Classroom.ps1](../classroom/Run-Classroom.ps1). Script kiểm SHA-256 hai JAR và dữ liệu đối chứng, dùng `javac --release 21` biên dịch mã chính, sau đó biên dịch client thử nghiệm với mã chính trên classpath. `TraceTest.main` [mở hai buổi thử](../src/test/java/ltm/TraceTest.java#L223). `ZoneSocketTest.main` [chạy sáu tình huống Wi‑Fi](../src/test/java/ltm/ZoneSocketTest.java#L20).

`src/main` chứa các lớp thực hiện nghiệp vụ. `src/test` chứa người dùng giả lập, đồng hồ có thể điều khiển và kết quả kỳ vọng. Cùng package `ltm` để thử các hàm package-private. Khi chạy demo, server thực sự mở socket loopback và đóng sau ca thử. Nhóm chưa triển khai dịch vụ công cộng hay ứng dụng điện thoại hoàn chỉnh.

## 2. Người gửi có đúng tài khoản và đúng lớp không?

- [Auth.challenge](../src/main/java/ltm/Auth.java#L57) phát thử thách. [Federation.login](../src/main/java/ltm/Federation.java#L52) là đường đăng nhập qua đơn vị cấp danh tính mô phỏng. [Auth.require](../src/main/java/ltm/Auth.java#L122) tra phiên hiện hành.
- [Host.route](../src/main/java/ltm/Host.java#L166) nhận yêu cầu. [Book.handle](../src/main/java/ltm/Book.java#L267) kiểm vai trò, chủ buổi, lớp và danh sách. Server suy ra danh tính từ phiên. Sinh viên không được xem danh sách ngoại lệ của lớp.
- [Classroom.bind và rebind](../src/main/java/ltm/Classroom.java#L71) liên kết khóa đăng nhập, khóa ký từng lượt và định danh chứng thư mạng. Khi đổi máy, xem cả phần thu hồi và xử lý yêu cầu cũ. Khóa riêng ở phía thiết bị. Các lớp test tự tạo khóa để giả lập, còn [KeyActivity](../classroom/mobile/KeyActivity.java) là thử nghiệm Android riêng.
- `access token` xác định phiên HTTPS. `check-in ticket` cấp bộ thông tin ngắn hạn cho một lượt, có mã ticket và hai khóa riêng theo chiều truyền. `nonce` của `/probe` buộc chữ ký gắn với lượt có giờ. Ba giá trị này có mục đích khác nhau.

## 3. Từ mã lớp tới ACK, gói đi như thế nào?

1. [Admission.project](../src/main/java/ltm/Admission.java#L14) tạo QR và mã dự phòng bốn chữ số cho một đợt tối đa 30 giây. [Admission.validate](../src/main/java/ltm/Admission.java#L31) giới hạn số lần sai mã theo sinh viên và buổi, lần lượt 3 và 15 trong cửa sổ 60 giây.
2. [Book.admit](../src/main/java/ltm/Book.java#L525) kiểm mã qua HTTPS trước khi cấp thông tin cho lần gửi. [Host](../src/main/java/ltm/Host.java#L82) cấu hình TLS 1.3. Mẫu dùng HTTP/1.1 trên TCP. TCP ACK chỉ xác nhận byte đã nhận ở tầng vận chuyển.
3. [Wire.seal và open](../src/main/java/ltm/Wire.java#L26) dùng AES-256-GCM. CHECKIN có 1 byte phiên bản, 1 loại, 16 mã ticket, 12 IV, 16 mã yêu cầu được mã hóa và 16 byte tag, tổng 62 byte. ACK của ứng dụng thêm 1 byte trạng thái và 8 byte thời gian thành 71. Kích thước này chưa gồm header mạng. IV của GCM khác nonce xác minh người dùng.
4. [Host.listen](../src/main/java/ltm/Host.java#L122) nhận UDP. [Host.writeLoop](../src/main/java/ltm/Host.java#L145) chuyển nhóm tối đa 32 gói sang [Book.group](../src/main/java/ltm/Book.java#L775). [Book.transaction](../src/main/java/ltm/Book.java#L136) gọi commit trước khi tạo gói phản hồi. Khi lỗi, nhánh rollback không phát ACK thành công.
5. [Book.record](../src/main/java/ltm/Book.java#L794) đọc giờ đã có trước khi thêm bản ghi. Cặp buổi và sinh viên là khóa chính. [Client.send](../src/main/java/ltm/Client.java#L107) giữ nguyên gói khi gửi lại, kiểm cả mã ticket và mã yêu cầu của ACK. [Client.recover](../src/main/java/ltm/Client.java#L147) tra `GET /me`, sau đó mới cân nhắc `POST /deliver` qua HTTPS với cùng dữ liệu. Mất ACK không đồng nghĩa với thiếu giờ. Nếu đã có giờ và mất riêng phản hồi của /confirm, [Client.reconcileUse](../src/main/java/ltm/Client.java#L189) tra /detail rồi khớp cả buổi và giờ. Không tự ghi lại khi chưa rõ kết quả.

**Câu hỏi thường gặp.** Dùng HTTPS từ đầu có được không? Được. UDP được chọn để nhóm xây dựng và đo cơ chế phản hồi, giới hạn chờ và gửi lại một thông điệp nhỏ. Khi mạng chặn UDP, HTTPS có thể hữu dụng hơn. Xem [số đo từng đường truyền](../classroom/evidence/transport) trước khi so sánh.

## 4. Người phòng bên vẫn bắt được Wi‑Fi thì sao?

Chạy `.\Chay-demo.cmd wifi`. Trong [zone-sockets.csv](../classroom/evidence/zone-sockets.csv), so `OUTSIDE`, `BORDER`, `BOTH_WRONG`.

- [Classroom.prove](../src/main/java/ltm/Classroom.java#L124) kiểm chữ ký của máy, phiên, nonce và hạn. Khi lấy dữ liệu từ [SignedWifiClient](../src/main/java/ltm/SignedWifiClient.java#L14), server gửi định danh chứng thư và nonce. Hai chữ ký dùng hai khóa riêng. Một xác nhận liên kết AP, một ràng buộc vùng đo với đúng liên kết, máy và lượt. Client sinh viên không khai tọa độ.
- [WifiZone.read](../src/main/java/ltm/WifiZone.java#L33) kiểm tầng, ba AP mốc khác nhau đã cấu hình, bán kính dương, nguồn ký và thời gian. Hai quan sát từ lúc ghi giờ và mới tối đa 5 giây. [classify](../src/main/java/ltm/WifiZone.java#L50) so **cả hình tròn sai số** với hình chữ nhật phòng. Bên trong hoàn toàn mới đủ điều kiện. Chạm hoặc cắt biên thì chờ. Nếu khoảng cách từ tâm đến điểm gần nhất của phòng lớn hơn bán kính, vùng ở hẳn ngoài.
- Phòng rộng 12 m, dài 10 m. Tại y = 5 m và bán kính 1 m, x = 6 m qua, x = 11 m chạm tường, x = 14,5 m nằm ngoài. Diện tích phủ AP đơn lẻ có thể bao trùm cả ba điểm.
- [Book.resolveLocation](../src/main/java/ltm/Book.java#L655) kiểm lại hạn ngay lúc ghi. Vùng ở hẳn ngoài chuyển `PENDING`. Nếu AP đã được xác thực nhưng chỉ đến một phòng khác, [Book.outside](../src/main/java/ltm/Book.java#L643) lưu mâu thuẫn, lần khớp sau không tự xóa được. Xác minh trễ hơn 90 giây cũng cần đối chiếu.
- [GET /exceptions](../src/main/java/ltm/Book.java#L285) trả `ids` cho các dòng cản chốt, `reviewIds` cho những ca cần xét riêng, `waitingCount` cho dòng có giờ thiếu dữ liệu và `missingCount` cho dòng thiếu giờ chưa được xử lý. [Mở lại xác nhận](../src/main/java/ltm/Book.java#L411) một lần trong 120 giây đầu của REVIEW, cho tối đa 60 giây. [Điều kiện](../src/main/java/ltm/Book.java#L626) yêu cầu đã có giờ và còn UNCHECKED. [Chốt sổ](../src/main/java/ltm/Book.java#L494) kiểm quyền, phiên bản và các dòng còn treo.

**Điểm cần nói thẳng.** Hai khóa có thể cùng xác nhận thông tin sai. Ba mã AP là khai báo của nguồn mô phỏng, Java không tự đo sóng hay tính khoảng cách từ cường độ tín hiệu. Sinh trắc trên máy có thể nhận một người đã được lưu từ trước. Không có số liệu khẳng định độ chính xác thực địa hoặc mức giảm thời gian của giảng viên.

## 5. Bao nhiêu việc chạy song song? Quá tải xử lý ra sao?

[LoadTest](../src/test/java/ltm/LoadTest.java) dùng virtual thread cho từng client đã đăng nhập, đồng loạt nhả chốt, tối đa 64 yêu cầu HTTPS đồng thời trên bộ phát. Mỗi Host có một sổ, hàng chờ UDP hữu hạn. Ghi một sổ theo thứ tự, các sổ khác có thể làm song song. [Tra cứu Wi‑Fi](../src/main/java/ltm/Classroom.java#L99) chạy ngoài khóa sổ với 8 suất mỗi Host và thời gian đợi tối đa 800 ms. Khi trở lại phải kiểm phiên và hạn lần nữa.

[Hẹn giờ](../src/main/java/ltm/Classroom.java#L39) giãn lúc xin nonce, không trì hoãn gửi CHECKIN. [ConfirmationRetry](../src/main/java/ltm/ConfirmationRetry.java#L9) cho gửi lại cùng bằng chứng khi nhận WAIT_NETWORK trong chế độ RETRY80, tối đa hai lần bổ sung còn đủ hạn. Đây là thử nghiệm client Java. Sau khi đóng, `/retry` lại là thao tác riêng do giảng viên mở, cần nonce mới. Đối chiếu [số đo](../classroom/evidence/zone-load.csv) có tính cả kết quả lỗi.

## 6. Nếu được hỏi cấu hình ở đâu?

Mở [.env.example](../.env.example), [LoadConfig.ps1](../classroom/LoadConfig.ps1) và [.gitignore](../.gitignore). Chỉ đọc ba khóa cho chế độ load. Để kiểm tra mà không lộ giá trị, chạy `git check-ignore -v .env` và `git ls-files -- .env .env.example`. Kết quả lệnh thứ hai chỉ có `.env.example`. Tệp đã được Git theo dõi vẫn được theo dõi dù thêm quy tắc ignore, nên luôn kiểm danh sách trước khi push.
