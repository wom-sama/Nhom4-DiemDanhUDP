# Thử nghiệm mạng với Java

Bắt đầu từ thư mục gốc. Tệp `Run-Classroom.ps1` kiểm SHA-256 hai thư viện và dữ liệu gốc, sau đó biên dịch bằng `--release 21`. Thư mục kết quả là `build/run/classroom`. Kết quả không được ghi đè vào bằng chứng công bố.

```powershell
.\Chay-demo.cmd --no-pause
.\Chay-demo.cmd online --no-pause
.\Chay-demo.cmd routes --no-pause
.\Chay-demo.cmd evidence --no-pause
.\Chay-demo.cmd frames --no-pause
.\classroom\Run-Classroom.ps1 all
```

| Lệnh | Điều cần đọc | Bằng chứng |
|---|---|---|
| demo | Thấy hai lần gửi cùng mã băm, mất yêu cầu, sai khóa, đóng sổ và khôi phục | [31 mốc](evidence/trace.csv) |
| online | 84 kiểm tra mã, danh sách, phân quyền, chốt và ngoại lệ | [Các dòng OK](evidence/online/cases.txt) |
| routes | 16 kiểm tra socket và đường dự phòng. Hai người dùng chung địa chỉ và cổng. Cùng gói đi từ 127.0.0.1 rồi 127.0.0.2 | [Bài thử](../src/test/java/ltm/RoutesTest.java) |
| evidence | Phát lại 794 dòng và kiểm sáu lớp 100 người | [Tám ca](evidence/online/online-replay.csv), [sáu lớp](evidence/online/online-class.csv) |
| frames | Thử nghiệm riêng hai giá trị liên tiếp, mỗi giá trị có hạn 3 giây | [Năm đầu vào](evidence/online/frames.csv) |
| all | Hồi quy luồng hiện hành, các thử nghiệm lịch sử và một lượt tải 100. Không tự chạy máy ảo | [Script](Run-Classroom.ps1) |

Các ca thử không yêu cầu tải danh sách thật lên GitHub. [LocalRoster](../src/main/java/ltm/LocalRoster.java) đọc tệp ngoại tuyến trong [RoutesTest](../src/test/java/ltm/RoutesTest.java). Tạo từ một nguồn tin cậy với cột duy nhất `student`. Lab dùng tài khoản giả. Không đặt dữ liệu người học vào cây mã nguồn.

## Đo tải và so sánh cách gửi

```powershell
.\classroom\Run-Classroom.ps1 load -Network ONLINE -Nodes 1 -People 100 -Run 1
.\classroom\Run-Classroom.ps1 load -Network DELIVER -Nodes 1 -People 100 -Run 1
.\classroom\Run-Classroom.ps1 load -Network ONLINE -Nodes 1 -People 10000 -Run 1
```

Cấu hình ưu tiên tham số lệnh, biến môi trường, [.env](../.env.example) rồi mặc định. Chỉ nhận ba tên cấu hình có trong tệp mẫu và các giá trị thuộc danh sách cho phép. ONLINE và DELIVER dùng **một** Host với bảng tra mã chung. Không cấu hình nhiều host cho buổi học nếu chưa có cách phân tuyến và đồng bộ mã.

[LoadTest](../src/test/java/ltm/LoadTest.java) khởi tạo trước tài khoản, phiên, khóa và danh sách giả. Máy phát tải làm nóng một GET, chuẩn bị socket và giải phóng các tác vụ cùng mốc. Tối đa 64 yêu cầu HTTPS đồng thời từ máy phát. Phép thử có mạng loopback thật, ký ECDSA phần mềm, H2 trên đĩa. Mỗi lần chạy khởi động lại JVM. Chưa tính đăng nhập, đọc camera, sinh trắc, thời gian người thật và mạng trường. Máy Windows, i7-12700H, RAM khoảng 40 GiB, JDK 25.0.1, heap tối đa 768 MiB.

ONLINE gửi CHECKIN qua UDP. Luồng ghi có thể gom 1–32 gói trong một COMMIT. DELIVER gửi frame cùng định dạng qua HTTPS và mỗi yêu cầu tự COMMIT. Không có UDP gửi trong lượt DELIVER. HTTPS dùng HTTP/1.1 trong TLS 1.3. Cả hai đều có /admit trước và /probe, /confirm sau. Vì cách ghi, giới hạn kết nối và số yêu cầu khác nhau, số liệu so được hai thiết kế, không tách được hiệu ứng riêng của giao thức.

**[15 lượt thử](evidence/online/load.csv)** gồm sáu cặp 100 client đảo thứ tự mỗi cặp và ba lượt 100 lớp × 100 client. Mỗi giá trị là trung vị các p95 tính từ mốc xuất phát chung. Số trong ngoặc là nhỏ nhất và lớn nhất của các p95, không phải khoảng tin cậy.

| Đường gửi | Tới phản hồi ghi giờ | Tới phản hồi đã ký |
|---|---:|---:|
| 100, UDP | 288 ms (260–307) | 532 ms (499–570) |
| 100, HTTPS | 361 ms (349–409) | 620 ms (588–697) |
| 10.000, UDP | 4,89 s (4,26–5,08) | 15,08 s (14,49–15,61) |

Mỗi lượt sắp tăng thời gian rồi lấy vị trí ceil(0,95 × số thành công). Cả 31.200 yêu cầu đều có biên nhận và chữ ký trong sổ mở lại. Bốn cột kiểm sai giờ, sai lớp, trùng và báo thành công sai đều bằng 0. Tại 10.000 client, lần gửi UDP đầu của người cuối rơi trong khoảng 4,41–5,24 giây kể từ mốc chung. Việc cấp ticket qua HTTPS đã giãn các gói ra. Không có bằng chứng rằng server nhận đồng thời 10.000 datagram trong một mili giây.

- `p95_us`, `both95_us` đo hai mốc ở bảng. `after_ticket95_us` tính từ ngay sau khi nhận ticket, gồm cả chờ kết nối và xử lý. Không cộng p95 của các đoạn với nhau.
- `client_p95_us` và `client_both95_us` bỏ thời gian chờ tác vụ bắt đầu chạy. `signed_reopened` kiểm chữ ký đã lưu trạng thái sau khi mở lại H2, không lưu dữ liệu sinh trắc.
- Máy phát ghi dữ liệu từng lượt trong `build/run/classroom/*.csv.gz`. `trace_sha256` là SHA-256 của nội dung giải nén dùng khi tổng hợp. Từng lần chạy sinh số ngẫu nhiên và thời gian khác nhau. Kho công khai chỉ giữ tổng hợp để giới hạn dung lượng.

## Điện thoại thử nghiệm

[Nhật ký Android](evidence/online/android.txt) gồm 66 kiểm tra trên một AVD dùng một lần, Android 11 API 30. APK nhận **nội dung** QR qua cấu hình tạm rồi tự tìm buổi. Ứng dụng không nhận sẵn mã buổi. Quan sát đường mặc định của hệ điều hành bằng ADB riêng ngoài ứng dụng. Không truyền tên mạng hoặc vị trí cho server. Trong máy ảo, 10.0.2.2 trỏ tới địa chỉ loopback máy chủ.

1. Thiết lập máy ảo riêng tên `N4CheckUse1216` trên cổng 5592, chỉ dùng cảm biến giả. Đặt khóa màn hình, đăng ký ngón mô phỏng 1. Không dùng điện thoại thật. [PhoneTest](../src/test/java/ltm/PhoneTest.java) kiểm cả tên AVD và API trước khi thử.
2. [Build-Phone.ps1](mobile/Build-Phone.ps1) cần Android SDK platform 36 và build-tools 36.0.0. Script tạo khóa ký thử ngắn hạn, xóa sau khi ký. Mỗi bản build dùng khóa ký mới. Cài APK thử trong AVD sạch bằng `adb -s emulator-5592 install -t build/classphone/lab-test.apk`.
3. Chạy `.\classroom\Run-Classroom.ps1 phone` lần lượt khi Wi-Fi ảo bật, và khi Wi-Fi ảo tắt, dữ liệu di động ảo bật. Với `handoff`, bắt đầu có Wi-Fi và dữ liệu di động. Bài thử tắt Wi-Fi sau ACK. Với `offline`, bài thử tắt cả hai trong lúc chờ ký rồi mở lại dữ liệu di động. Các lệnh này chỉ dùng cho máy ảo thử riêng.
4. Thêm ngón mô phỏng 2 sau khi khóa đã tạo và chạy `changed`. Chạy `preexisting` để tạo khóa mới khi đã có hai ngón, thử ngón 2. Thêm ngón mới sau tạo khóa làm khóa cũ vô hiệu trên cấu hình đã thử. Những ngón có sẵn có thể cùng xác thực. Không suy ra danh tính chủ máy từ một lần ký.

## Dữ liệu lịch sử

[REVISION.md](REVISION.md) tách các thử nghiệm Wi-Fi và lấy mẫu cũ khỏi ONLINE. Lệnh `wifi` chỉ dùng để tái hiện phản ví dụ của bản cũ. Xem [bản đồ code](../docs/Bao-ve-code.md) để trả lời về trạng thái và API.
