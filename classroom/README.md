# CLASS · Hướng dẫn chạy và đọc bằng chứng

Chạy tại chỗ bằng [Chay-demo.cmd](../Chay-demo.cmd) từ thư mục dự án. Script gọi chế độ `demo` để vừa kiểm network vừa hiển thị các sự kiện thật theo thứ tự. Điện thoại và Wi-Fi dùng trong đoạn minh họa này là mô phỏng. Mục 7 là phép thử Android riêng. Có thể dùng `.\classroom\audit\check-demo.ps1` để kiểm lại 30 sự kiện và hai dòng xuất sổ.

## 1. Phạm vi

Mọi lệnh dưới đây chạy từ thư mục gốc của gói, nơi có Run.ps1. Dùng PowerShell, java, javac và keytool của JDK 21 trở lên. Bản kiểm dùng JDK 25.0.1, đích Java 21. Không cần mạng ngoài. Script xác minh SHA-256 của hai JAR, danh sách tám lớp và tập dữ liệu gốc trước khi chạy. Không sửa các tệp CSV hoặc đổi xuống dòng bằng Excel.

Kết quả lưu ở build/run/classroom. Chỉ đọc kết quả mới khi lệnh thoát thành công. H2 và khóa dùng trong từng lần chạy là tạm thời. Tên tệp của cùng tham số có thể được dùng lại. Với bài tải, dùng -Run khác để giữ lần trước. Thư mục [evidence](evidence) là bản đã dùng trong báo cáo.

## 2. Theo dõi hai sinh viên

~~~powershell
.\classroom\Run-Classroom.ps1 network
Import-Csv .\build\run\classroom\trace.csv | Select-Object seq,actor,operation,result,payload_bytes,recorded_local
~~~

1. Xem sự kiện 1–6. Mỗi tài khoản LTM04 đăng nhập bằng mật khẩu và chữ ký. Giảng viên mở buổi từ lịch và lấy mã. SV01 quét QR. Trong lab, ZXing dựng và đọc ảnh trong bộ nhớ.
2. Sự kiện 7–12. Server đã ghi 08:00:05. ACK đầu bị bộ chuyển tiếp thử nghiệm bỏ. Hai CHECKIN giống nhau, ACK thứ hai xác nhận giờ cũ. /probe và /confirm dùng chữ ký theo lượt và dữ liệu Wi-Fi dựng trong bộ nhớ.
3. Sự kiện 13–18. SV02 dùng bốn số. Mất gói CHECKIN đầu, đến lần sau mới có giờ 08:00:09. Vị trí thiết bị không khớp nên client nhận WAIT_NETWORK. Việc mất UDP không quyết định có mặt hay vắng.
4. Sự kiện 19–25. Chuyển REVIEW. GET /exceptions còn SV02, chốt sớm bị 409. Giảng viên xác minh trực tiếp, ghi lý do và chốt FINAL. Cả hai giờ được giữ nguyên. Đồng hồ sinh ra recorded_local do bộ thử điều khiển. elapsed_us đo thời gian chạy thực.
5. Sự kiện 26–30 là LTM05 riêng, gồm mất cả ba ACK, tag không hợp lệ và POST /deliver. Client.send tự tra cứu qua GET /me. Trace chủ động gọi /deliver với frame cũ. Chế độ review kiểm thêm việc Client.send tự chuyển kênh khi đủ điều kiện.

## 3. Thử theo mục đích

~~~powershell
.\classroom\Run-Classroom.ps1 all
~~~

all gọi lần lượt các chế độ bên dưới. Có 412 điều kiện kiểm từ ledger đến term, kèm một phép tải 100 người mặc định. Số điều kiện kiểm bao gồm đối chứng có chủ ý cho thấy giới hạn. Dòng PASS cho biết chương trình trả đúng kết quả mong đợi của phép thử, kể cả khi phép thử mong đợi nhìn thấy một điểm yếu.

| Chế độ | Số kiểm | Điều đọc được |
|---|---:|---|
| ledger | 4 | Mở CLASS từ lịch, chặn chuyển sang kiểm mẫu và không quy vắng lúc ngừng nhận. |
| review | 32 | Mâu thuẫn vùng, mốc thời gian, dự phòng, điều tiết và đóng khi luồng ghi đang bận. |
| proof | 50 | Khóa đăng nhập, ký mỗi lượt, truy vấn mạng, đồng thời và đóng sổ. |
| boundary | 18 | Khu vực dùng chung, đổi máy, ràng buộc và thu hồi. |
| teaching | 33 | Lịch, danh sách, QR/mã 4 số, thêm SV107, trường hợp phản ánh và chốt. |
| observations | 20 | Hai dịch vụ riêng ở hai cổng HTTPS. Một nguồn quan sát giả lập. |
| stagger | 22 | Một lớp 100 người đã có giờ và chữ ký, thử lại /confirm khi nguồn chậm. |
| cohort | 41 | Tám lớp gốc và 23 đối chứng, giả định tín hiệu mới, kiểm trực tiếp các hàm Java. |
| network | 20 | LTM04 và LTM05 qua socket, có bộ chuyển tiếp chủ động gây mất gói. |
| roundtrip | 148 | Ba loạt cho tám lớp, truyền HTTPS, UDP, trả dữ liệu Wi-Fi có chữ ký qua HTTPS riêng và xuất sổ. |
| term | 24 | Phân quyền thời gian còn lại, ba mốc giờ và lịch sử hai học kỳ. |

Các chế độ mạng dùng khóa và thông tin định danh thử. Không có tài khoản quản trị chung trong giao diện. Phiên gọi dịch vụ Wi-Fi chỉ dùng giữa các chương trình, tách khỏi phiên sinh viên.

## 4. Tám trường hợp gốc

- Hai tệp nguồn trong campus/evidence được giữ nguyên. Bộ dựng nhận LAB36, 39, 78, 81, 120, 123, 162 và 165. Mỗi người có giờ, có một người thế chỗ mỗi lớp, ba người được kiểm mẫu theo phương án cũ.
- Trong bảng [replay](evidence/replay.csv), sai lệch theo từng tín hiệu lần lượt là 8, 4, 4 và 0. Hai tín hiệu bổ sung được tạo theo giả thiết của từng tình huống. Nhãn thực tế chỉ có ở bộ dựng và bước chấm. Kết quả không phải tỷ lệ phát hiện trong lớp thật.
- BASE trong [roundtrip](evidence/roundtrip.csv) có 794 biên nhận, 790 lượt tra nguồn và 8 người cần gặp. Bốn người mượn máy không ký được nên không gọi dịch vụ quan sát. LATE cho ba người hợp lệ mỗi lớp chờ thêm 100 ms theo đồng hồ kịch bản. Kết quả 32 người chờ còn 8, 814 lượt tra nguồn. Giờ tại từng người ở [roundtrip-users](evidence/roundtrip-users.csv). Bộ [ba loạt mới](evidence/revision/roundtrip.csv) có thêm REVIEW. Sau khi đóng buổi, giảng viên mở /retry đúng một phút. Ba máy mỗi lớp xin nonce mới, ký lại và giữ giờ gốc.
- Mỗi người đi học hợp lệ được giả định ký được và ở đúng vùng. CTRL22 và CTRL23 cho thấy hai kiểu nhận nhầm. Khi nguồn gián đoạn kéo dài ở CTRL21, cả 100 dòng vẫn chờ. Ở các tình huống cho phép đối chiếu, bộ thử giả định giảng viên xác minh đúng.

## 5. Tải 100 người và 100 lớp

~~~powershell
.\classroom\Run-Classroom.ps1 load -People 100 -Nodes 1 -Run 0
.\classroom\Run-Classroom.ps1 load -People 10000 -Nodes 1 -Run 0
.\classroom\Run-Classroom.ps1 load -People 10000 -Nodes 4 -Run 0
.\classroom\Run-Classroom.ps1 load -People 10000 -Nodes 4 -Run 0 -Network WAIT80
.\classroom\Run-Classroom.ps1 load -People 10000 -Nodes 4 -Run 0 -Network PAIR80
.\classroom\Run-Classroom.ps1 load -People 10000 -Nodes 8 -Run 0 -Network PAIR80
~~~

- Chỉ chạy từng phép tải một. Một lớp dùng một sổ. 100 lớp dùng một, bốn hoặc tám sổ. Mỗi Host và H2 là một phân vùng logic, tất cả ở cùng JVM với heap tối đa 768 MiB. Không tạo máy ảo cho từng lớp. Cần đủ socket UDP và cổng nguồn của máy thử.
- Mỗi người đã đăng nhập có một virtual thread và một DatagramSocket. Điểm xuất phát chung, tối đa 64 yêu cầu HTTPS đồng thời trên toàn bộ bộ phát. /admit, UDP, /probe và /confirm nằm trong thời gian đo. Dữ liệu Wi-Fi tạo trong bộ nhớ, không phải 10.000 điện thoại, không mô phỏng thời gian đặt ngón tay.
- FAST trả ngay. Ba cấu hình có 6 lần chạy mỗi loại ở evidence và evidence/repeat, tổng 120.600 lượt. Trên mỗi lần, lấy phần tử thứ ceil(0,95 × n) từ 1, sau đó lấy trung vị của sáu p95 theo cấu hình. Cửa sổ 15 giây tính từ lúc cấp thử thách, không từ lúc tất cả được phép bấm.
- WAIT80 và PAIR80 đều thêm 80 ms ở nguồn mô phỏng. WAIT80 xếp từng yêu cầu riêng. PAIR80 giữ một suất của bộ phát từ trước /probe cho tới hết /confirm. PAIR80 không gộp API hoặc nới thời hạn. Xem thêm PACED80 trong [kết quả điều tiết phía server](REVISION.md). Đây là thí nghiệm cách phát tải có giới hạn.
- [delays.csv](evidence/delays.csv) dùng p95_all_us cho tất cả kết quả, kể cả từ chối. both95_us trong CSV thô chỉ tính những lượt được xác nhận. WAIT80 bốn sổ có 22.427 lượt HTTP 403 vẫn giữ được giờ trong ba lần 10.000 người. Phải đọc cả số chờ trước khi so thời gian. Không suy diễn mọi 403 là một lỗi duy nhất. Thử chậm tách riêng 15 lần, 90.600 lượt. Tổng hai loạt 211.200 lượt truyền.
- Phép thử stagger bắt đầu từ bước /confirm sau khi đã ghi giờ. Phép thử này gọi hàm trực tiếp, có giới hạn tám truy vấn mỗi sổ, không cộng vào các lượt tải truyền đủ kênh. ConfirmationRetry là chính sách client thử trong Java.

## 6. API rút gọn

HTTP/1.1 qua TLS 1.3. Tiền tố /v2. Dữ liệu POST có kiểu application/x-www-form-urlencoded. Sau đăng nhập dùng Authorization dạng Bearer. S là /sessions/{sid}. H là /campus/{sid}.

| Quyền | Yêu cầu | Giới hạn chính |
|---|---|---|
| Tài khoản | POST /challenge, /login hoặc /campus/identity. POST /logout. | Phiên 15 phút. Máy mới dùng MOVE qua nguồn danh tính mô phỏng, cần liên kết khóa theo lượt và chứng thư mới. |
| Theo vai | GET /campus/home, /campus/terms. POST /campus/schedule hoặc /campus/history với term. | Chỉ lớp thuộc phạm vi. Học kỳ chỉ tổng hợp FINAL. |
| Giảng viên | POST H/open, GET H/diff, POST H/apply, POST H/search. GET S/project. | Chọn từ lịch, xác nhận digest khi bổ sung, tải lại mã khi hết hạn. |
| Sinh viên | POST S/admit với qr hoặc code. Gửi CHECKIN bằng UDP. GET S/me và S/detail. | CHECKIN 62 byte, ACK 71 byte. /deliver thử riêng với frame gốc. |
| Sinh viên | POST S/probe rồi POST S/confirm với nonce và signature. POST S/appeal khi REVIEW. | 15 giây hoặc sớm hơn nếu cửa sổ đóng. Xác thực lại trên điện thoại. |
| Dịch vụ mô phỏng | POST /wifi/observe tại cổng HTTPS khác với cert và nonce. | Kiểm chữ ký dữ liệu và thiết bị, vùng phủ, giờ. Không nhận danh tính hoặc mẫu sinh trắc trong body. |
| Giảng viên | GET S, S/summary, S/exceptions. POST S/close, S/retry, S/review, S/batch, S/finalize. GET S/export. | Mỗi lựa chọn phải rõ. Có thể mở bổ sung 60 giây một lần trong 120 giây đầu sau khi đóng. Chỉ chốt khi đủ kết luận. |
| Giảng viên | GET S/audit. POST S/audit-page với before. | Nhật ký theo buổi, mỗi lần tối đa 100 sự kiện. |

GET S/detail trả at của biên nhận, lastConfirmedAt của lần xác nhận tự động cuối cùng và judged của quyết định trực tiếp cuối. Đọc cùng decision. Các mốc bằng 0 khi chưa có sự kiện tương ứng. retryRemainingMs chỉ dương cho chính sinh viên có biên nhận, chưa kết luận và đang được phép xác nhận bổ sung. Đếm ngược chỉ phục vụ hiển thị, server kiểm lại điều kiện khi xử lý. Không lưu riêng mốc quan sát AP trong sổ CLASS.

## 7. Trình thử Android

Không bắt buộc để chạy all. Phần này dành cho môi trường thực hành có Android SDK cài sẵn. Ảnh chụp kết quả và tệp [phone](evidence/phone.txt), [changed](evidence/changed.txt), [preexisting](evidence/preexisting.txt) đi kèm. Không có khóa ký, APK hay đĩa máy ảo trong gói.

- Dùng API 30 với AVD dùng riêng N4CheckUse1216 tại emulator-5592 và ứng dụng vn.s5.classprobe. PhoneTest từ chối sai tên AVD. Cần platform-tools, Build Tools 36.0.0 và android-36 để biên dịch.
- Dựng APK bằng .\classroom\mobile\Build-Phone.ps1. Cài build/classphone/lab-test.apk chỉ lên AVD này. Trên thiết bị thử, đăng ký một vân tay mô phỏng ID 1 trước khi chạy chế độ phone, để thiết bị mở khóa. Tệp ký APK thử có thời hạn ngắn. Không dùng trên thiết bị cá nhân.
- Chế độ phone kiểm khóa, từ chối khi chưa được xác thực, Android gửi UDP và xác thực mỗi lượt. Đăng ký thêm vân tay 2 trên chính AVD trước khi chạy changed. Giữ nguyên cài đặt, dữ liệu ứng dụng và khóa giữa hai bước. Chữ ký cũ không dùng được.
- Sau đó chạy preexisting. Khóa dùng theo lượt được tạo lại khi máy đã có cả hai vân tay. Ngón thứ hai ký được. Cơ chế xác thực hệ điều hành không bảo đảm ai là chủ tài khoản. Cả ba chế độ dùng cảm biến mô phỏng và nguồn dữ liệu mạng giả.

## 8. Đọc phép đo độc lập

~~~powershell
python .\classroom\audit\verify.py
~~~

Tùy chọn, dùng Python 3.10 trở lên, chỉ thư viện chuẩn. Kiểm số liệu đã lưu, không chạy tải. Kết quả tính lại đặt ở build/run/audit. Phiên bản mã tại các lần đo được mô tả trong [căn cứ](audit/README.md). Các phép tính hỗ trợ tài liệu, toàn bộ phần mạng và thử nghiệm người dùng chạy bằng Java.
