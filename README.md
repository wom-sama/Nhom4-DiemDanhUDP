# Nhóm 4 · Ứng dụng điểm danh trực tuyến bằng giao thức UDP

Lập trình mạng S5. Bản thuyết trình hiện tại dùng **CLASS** trong [classroom](classroom/README.md). Chỉ giảng viên phụ trách và sinh viên có tên trong lớp tương tác với nhau. Không yêu cầu người thứ ba hoặc thiết bị chuyên dụng trong phòng. Đây là nguyên mẫu Java kiểm chứng luồng mạng trên máy cục bộ. Web và giao diện ứng dụng là phác thảo.

## Theo dõi một lượt điểm danh

1. Giảng viên mở buổi theo lịch. Sinh viên đăng nhập, quét QR hoặc nhập mã bốn số. Kênh HTTPS sử dụng HTTP/1.1 qua TLS 1.3 trên TCP. Access token xác định phiên đăng nhập. Check-in ticket chỉ cho phép gửi một lượt trong buổi đã chọn.
2. Client gửi CHECKIN 62 byte qua UDP. Server kiểm AES-GCM và điều kiện ghi. H2 commit trước khi trả ACK 71 byte. ACK của ứng dụng xác nhận kết quả ghi, chưa xác nhận danh tính người có mặt.
3. Nếu mất phản hồi, máy tra GET /me. Trong CLASS, khi sổ chưa có giờ, buổi đang mở và còn hạn thì client có thể tự gửi lại chính frame cũ một lần qua POST /deliver. Client rút ngắn lịch chờ nếu sắp hết hạn.
4. Điện thoại ký nonce. Server kiểm chữ ký, chứng thư và quan sát do nguồn Wi-Fi giả lập ký. Giảng viên xử lý các dòng chưa rõ. Thử lại sau đóng chỉ xét biên nhận có từ trước. Việc chốt sổ đòi hỏi xử lý xong các ngoại lệ.

**[Đọc các phép thử và giới hạn](classroom/REVISION.md)** · [Lớp xử lý](classroom/Classroom.java) · [Kênh mạng](src/ltm/Host.java) · [Ghi sổ](src/ltm/Book.java) · [Client](src/ltm/Client.java) · [Định dạng gói](src/ltm/Wire.java)

## Chạy phần minh họa

Cần Windows, PowerShell và JDK 21 trở lên với java, javac và keytool cùng bộ. Hai thư viện H2 và ZXing đi kèm được kiểm SHA-256 trước khi biên dịch. Xem [nguồn và giấy phép](NOTICE.md). Thư mục build do chương trình tạo tại máy chạy. Tên, mã, thời điểm, tài khoản và tín hiệu trong các kịch bản đều là dữ liệu thử.


Sau khi clone repo, mở [Chay-demo.cmd](Chay-demo.cmd) ngay tại thư mục gốc để biên dịch và chạy trực tiếp. Cửa sổ hiển thị port HTTPS và UDP thực tế, 30 sự kiện mới, thời điểm ghi và kết quả của SV01, SV02. LTM05 có khoảng lặng hơn 7 giây khi cố ý bỏ ba ACK. Đợi dòng `PASS network 20` trước khi sử dụng kết quả. Cửa sổ dừng để đọc. Bấm một phím để đóng. Tệp này chỉ gọi Run-Classroom.ps1 với chế độ demo, sử dụng Windows PowerShell và JDK từ 21.

Hoặc mở PowerShell tại thư mục dự án và chạy từng dòng tùy mục đích.

~~~powershell
.\Chay-demo.cmd --no-pause
.\classroom\Run-Classroom.ps1 network
.\classroom\Run-Classroom.ps1 roundtrip
.\classroom\Run-Classroom.ps1 all
~~~

- **network** thực hiện đăng nhập, mở LTM04, cấp mã, gửi gói, cố ý bỏ một ACK và một CHECKIN, đối chiếu SV02 rồi chốt. LTM05 thử mất cả ba ACK, gói sai tag và kênh HTTPS dự phòng. Mở [trace đã dùng trên slide](classroom/evidence/trace.csv).
- **roundtrip** nối hai dịch vụ HTTPS và một kênh UDP cho chính tám lớp từng nhận nhầm người. Chạy ba lượt BASE, LATE và REVIEW. Trong REVIEW, giảng viên đóng buổi rồi mở lại đúng bước xác nhận cho người đã có biên nhận.
- **all** chạy các bài CLASS thường quy và một lớp 100 người. Không khởi động Android hoặc mặc định chạy 10.000 tài khoản. Muốn xem từng chế độ, xem [hướng dẫn và phạm vi số đo](classroom/README.md).

Kết quả mới ghi vào build/run/classroom. Thư mục classroom/evidence lưu dữ liệu dùng để đối chiếu bài thuyết trình. Không sao chép chồng lần chạy mới lên bằng chứng cũ. Do dùng mã ngẫu nhiên, mỗi lần sẽ có QR, ticket, dấu gói và thời gian thực khác nhau.

## Bản gốc và thí nghiệm riêng

| Thư mục | Mục đích |
|---|---|
| src/ltm, test/ltm | Mã mạng và lưu trữ dùng chung, kiểm hồi quy qua .\Run.ps1 test. |
| campus | Cung cấp lịch, nguồn danh tính mô phỏng, tiện ích QR và bản dữ liệu gốc 16.674 dòng. Các bài kiểm ở đây tái tạo phương án cũ để so sánh. |
| classroom | Luồng CLASS dùng mã 4 số hoặc QR, hai khóa của ứng dụng và nguồn dữ liệu Wi-Fi mô phỏng. Điểm bắt đầu của bài hiện hành. |
| experiment | Phép so UDP với HTTPS dùng lại kết nối ở slide 9. Nhánh đối chứng có dịch vụ riêng, khác với đường /deliver của CLASS. |
| lib và NOTICE.md | Thư viện H2, giấy phép và xuất xứ. ZXing nằm trong campus. |

Những lệnh demo đời đầu và các chế độ SAMPLE, FULL, ASSISTED thuộc bộ so sánh. Không dùng các kết quả đó để giới thiệu giao diện hoặc chính sách của CLASS. Mã nguồn và thư viện nằm tại dự án này. Chương trình chỉ tạo tệp biên dịch và kết quả mới trong build. Lặp lại một chế độ ghi đè kết quả thử tạm của chính chế độ đó. Không chạy hai lượt ghi cùng tên cùng lúc.

## Giới hạn

Tài khoản, danh sách và dữ liệu vùng mạng được tạo riêng. Chỉ mở port động trên loopback của máy thử. Không dùng khóa, mật khẩu hoặc hạ tầng trường. Tám trường hợp kiểm được là kết quả có điều kiện. Mẫu vân tay dùng chung từ trước và vùng phủ Wi-Fi gán sai vẫn có thể làm hệ thống nhận nhầm. Không xem lỗi mạng là kết luận vắng. Xem [bảng đối chứng](classroom/evidence/replay.csv) và [kết quả ba lượt truyền](classroom/evidence/revision/roundtrip.csv).
