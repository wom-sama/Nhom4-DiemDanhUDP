# Điểm danh qua UDP bằng Java

Điện thoại đã gửi yêu cầu nhưng chưa thấy phản hồi. Có nên gửi lại? Server có ghi hai lần không? Nếu người ở xa nhận được mã còn hạn thì chữ ký trên điện thoại chứng minh được gì?

Dự án cho phép chạy thử các câu hỏi đó trên **Java 21 trở lên**. HTTPS cấp quyền và tra sổ. UDP chuyển một yêu cầu điểm danh và nhận phản hồi. Server chỉ xác nhận đã ghi sau khi H2 lưu thành công. Mọi ca chạy chính dùng tài khoản thử, **không cần quản trị Wi-Fi, tài khoản trường, GPS hay thiết bị đặt trong phòng**.

**[Đọc code khi thuyết trình](docs/Bao-ve-code.md)** · [Chạy từng phép thử](classroom/README.md) · [Các kết quả đã kiểm](classroom/evidence/online) · [Thư viện và giấy phép](NOTICE.md)

## Chạy ngay trên Windows

Từ thư mục gốc, mở PowerShell và chạy một lệnh. Cần có `java` và `javac` trong PATH hoặc JAVA_HOME.

```powershell
.\Chay-demo.cmd
```

Đọc hai tình huống trong cùng buổi học. Đồng hồ ví dụ giúp lặp lại phép thử. Socket, TLS, mã hóa và H2 chạy thật trên loopback.

* **A mất ACK.** Server đã ghi lúc 08:00:05. Client gửi lại đúng gói. Server trả giờ cũ. A ký xác nhận. Giảng viên duyệt lượt đã ký.
* **B mất CHECKIN.** Lần gửi tiếp theo mới ghi lúc 08:00:09. Chữ ký sai khóa bị từ chối. B phản ánh. Giảng viên kiểm tra tại lớp và xác nhận trực tiếp trong kịch bản. Giờ cũ vẫn còn.

[Đọc 31 sự kiện](classroom/evidence/trace.csv) và [hai dòng kết quả](classroom/evidence/trace-roster.csv). Hai cột thời gian mang ý nghĩa khác nhau. `elapsed_us` đo thời gian chạy thật. `recorded_local` dùng giờ của ca thử.

## Tìm đúng buổi và đúng người

Giảng viên mở buổi theo lịch và danh sách được cấp. Sinh viên đăng nhập, quét QR hoặc nhập **một mã 6 chữ số**. Server tự tìm buổi, kiểm quyền và trả thông tin lớp cùng check-in ticket dùng ngắn hạn. App dùng ID từ phản hồi cho các bước sau. Khi tra lịch sử, người học vẫn có thể lọc theo học kỳ.

Khi đổi Wi-Fi, chuyển sang dữ liệu di động hoặc chia sẻ hotspot, server tiếp tục dựa vào tài khoản, khóa và bản ghi. Hai người có thể dùng chung địa chỉ IP. Một người có thể đổi địa chỉ trong khi gửi lại. [Thử trên socket](src/test/java/ltm/RoutesTest.java) và [kết quả trên Android Emulator](classroom/evidence/online/android.txt) minh họa hai góc nhìn khác nhau.

**Giới hạn về điểm danh hộ.** Một người ở xa có đúng mã và tự ký bằng máy của mình vẫn có thể tạo ra cùng dữ liệu với người trong lớp. Trong [tám tình huống cũ](classroom/evidence/online/online-replay.csv), bốn ca không ký được còn chờ. Bốn ca chuyển mã có thể được duyệt nhầm nếu giảng viên chấp nhận mọi lượt đã ký. Đây là các đầu vào dựng để thử logic. Không suy ra tỷ lệ gian lận trong lớp thật.

## Mở đúng thư mục

- [src/main/java/ltm](src/main/java/ltm) chứa server, client và logic xử lý. Đọc `Client`, `Host`, `Wire` và `Book` trước.
- [src/test/java/ltm](src/test/java/ltm) chứa các chương trình thử, kể cả máy phát tải. [classroom/mobile](classroom/mobile) là APK thử khóa thiết bị.
- [classroom](classroom) chứa lệnh chạy và kết quả. Luồng hiện hành là `ONLINE`. Các phép định vị Wi-Fi cũ phục vụ đối chứng riêng.

Có thể dùng [.env.example](.env.example) khi thử tải. Không cần tạo `.env` để chạy demo. [.gitignore](.gitignore) loại dữ liệu cục bộ, khóa, cơ sở dữ liệu, file build và gói cài đặt. Lệnh chạy ghi kết quả mới vào `build/run/classroom`.

## Phạm vi đã chạy

Đã thử trên máy tính và một Android Emulator API 30. Dữ liệu QR vào APK được cấp sẵn. Việc đọc ảnh QR dùng ZXing trong Java. Chưa kiểm camera, SIM, hotspot vật lý, hạ tầng HUTECH hay thời gian thao tác của giảng viên thật. Web giảng viên là thiết kế. Trong demo, một client Java đóng vai giảng viên. Server chỉ lắng nghe loopback và tạo chứng thư thử. Muốn dùng qua mạng di động cần endpoint có thể truy cập từ ngoài, chứng thư hợp lệ, dịch vụ định danh tin cậy và thử chính sách mở cổng UDP của nơi triển khai.

Tài liệu nền gồm [UDP](https://www.rfc-editor.org/rfc/rfc768), [hướng dẫn ứng dụng UDP](https://www.rfc-editor.org/rfc/rfc8085.html), [TLS 1.3](https://www.rfc-editor.org/rfc/rfc8446.html), [Android Keystore](https://developer.android.com/privacy-and-security/keystore) và [chia sẻ mạng trên Android](https://source.android.com/docs/core/ota/modular-system/tethering).
