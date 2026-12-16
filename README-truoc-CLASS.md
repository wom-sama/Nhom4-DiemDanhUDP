# Nhóm 4 · Ứng dụng điểm danh trực tuyến bằng giao thức UDP

Môn Lập trình mạng, lớp S5. Đây là nguyên mẫu mạng có máy chủ, hai vai trò, máy khách Java và trình thử Android. Mọi số liệu dùng tài khoản giả. Hệ thống chỉ lắng nghe trên 127.0.0.1 ở cổng động. Bản Android dùng địa chỉ máy chủ 10.0.2.2 của Android Emulator. Giao diện sinh viên và trang quản lý trên web là phác thảo tách rời.

## Năm lệnh minh họa trọng tâm

Chạy từng lệnh từ thư mục chứa Run.ps1. Dùng dữ liệu tổng hợp trên máy cục bộ. Không cần máy ảo cho các lệnh dưới đây.

~~~powershell
.\Run.ps1 demo
.\campus\Run-Campus.ps1 all
.\scale\Run-Scale.ps1 -QueueTest
.\overlap\Run-Overlap.ps1
.\journey\Run-Journey.ps1
~~~

- **Gói tin và sự cố mạng.** LTM04 là buổi hai sinh viên mô tả trong bài nói. Xem [giao thức cơ sở](docs/Giao-thuc-v2.md).
- **Xác thực và chống điểm danh hộ.** [Bản thử mở rộng](campus/README.md) có QR và mã dự phòng bốn số, thay khóa, phản hồi từ trạm phòng, kiểm thẻ mô phỏng, duyệt ngoại lệ và đối chứng. Không thay quy tắc của FULL hoặc SAMPLE.
- **Đồng thời và tải.** [Bộ thử tải](scale/README.md) chạy 100 hoặc 10.000 tài khoản, một hoặc nhiều sổ độc lập. Báo cáo dùng 60 lượt đã lưu ở [runs.csv](scale/evidence/runs.csv). Thư mục build chỉ chứa kết quả chạy lại.

- **Từ nhập lớp tới chốt sổ.** [Bốn buổi 107 người](journey/README.md) có 15 kiểm tra danh sách và 103 kiểm tra tích hợp, gồm mất ACK, mất đường gửi, phản ánh tới muộn, sai thẻ và trạm mất độ tin cậy. Đối chiếu lại 428 dòng sau khi mở lại H2.
- **Mất ACK sát giờ đóng.** [Thử hai tác vụ bất đồng bộ](overlap/README.md) có 27 kiểm tra và một bộ đo riêng gồm 12 lượt, so sánh chờ biên nhận với lấy xác nhận phòng ngay khi có ticket.

- **Giảng viên bị timeout khi lưu.** [Đọc lại sổ sau khi quá hạn](readback/README.md) có 23 kiểm tra. Hai tình huống cùng im lặng ở client nhưng khác trạng thái trong H2. Tài liệu giữ cả log một lượt Capacity từng dừng ở POST /review và sáu lần chạy lại.

- **Cách xác nhận ảnh QR.** [Bộ xác minh ảnh tạo trực tiếp](projection/README.md) thử cùng 4.096 nội dung trước và sau khi sửa cách đọc ZXing. Có 16 ảnh gặp lỗi trước sửa và 0 lỗi sau sửa. Camera thật chưa được thử.

## Chạy từ PowerShell trên Windows

Cần **JDK 21 trở lên**, gồm javac, java và keytool. Đã chạy bằng JDK 25.0.1 với `--release 21`. Dùng thư mục đã giải nén, không chạy trực tiếp bên trong ZIP. Thư viện H2 có sẵn trong lib. Không cần Maven, cài dịch vụ, sửa tường lửa, kết nối Internet hay tạo máy ảo để chạy năm bài trên máy tính.

```powershell
# Chạy tại thư mục gốc của repo.
.\Run.ps1 demo
.\Run.ps1 test
.\Run.ps1 load
.\Run.ps1 hundred
```

Có thể chạy `.\Run.ps1 all` để thực hiện cả bốn lệnh trên theo thứ tự kiểm tra, minh họa, tải 40 và 100. Toàn bộ quá trình có thể mất vài phút. Script chỉ in kết quả của từng lệnh sau khi lệnh đó kết thúc. Trình thử xác thực mã băm SHA-256 của H2, biên dịch lại và đặt giới hạn heap Java 192 MiB. Nếu JAVA_HOME có sẵn, cần trỏ tới JDK phù hợp. Không cần tắt kiểm tra chứng thư hoặc thay đổi chính sách toàn máy.

**Cách đọc dữ liệu**. Thư mục [evidence](evidence/) là số đo được dùng trong báo cáo. Các lần chạy mới của Run.ps1 ghi đè đúng tên tệp trong `build/run/evidence`, tách khỏi dữ liệu gốc. Server tự đóng. H2 và chứng thư thử nằm trong thư mục tạm rồi được dọn khi chạy xong. Không đổi thư mục làm việc sang thư mục dữ liệu gốc để gọi trực tiếp các lớp thử.

| Lệnh | Điều cần quan sát | Tệp |
|---|---|---|
| demo | LTM04, mất ACK và mất CHECKIN có kết cục khác nhau ngay mốc đóng | scenario.txt, LTM04.csv, audit.tsv |
| test | 104 kiểm tra có khẳng định. Lỗi làm JVM kết thúc với mã khác 0 | checks.txt |
| load | 1 lượt làm nóng, 5 lượt đo với 40 máy khách, mỗi lượt có 5 lần gửi lại | load.csv, load.txt, rtt.csv, LTM41.csv |
| hundred | 1 lượt làm nóng, 3 lượt đo với 100 máy khách, mỗi lượt có 10 lần gửi lại | 100-load.csv, 100-load.txt, 100-rtt.csv, LTM101.csv |
| android, edge | Tùy chọn riêng, chỉ chạy khi đã chuẩn bị G4Lab như [hướng dẫn này](android/README.md) | android.csv, android-edge.csv |

## Đối chứng UDP và HTTPS ở trang 9

Dùng `.\experiment\Run-Compare.ps1` để chạy phép đối chứng cục bộ. [Phương pháp, mã và ba bộ dữ liệu gốc](experiment/README.md) tách riêng việc lấy check-in ticket với thời gian gửi và xác minh ACK. Kịch bản này nằm ngoài lệnh all. Bản cơ sở chỉ nhận CHECKIN qua UDP. Riêng cấu hình campus có thêm POST /deliver qua HTTPS.

## Sĩ số, tốc độ đối chiếu và khôi phục

Năm lệnh bổ sung chạy riêng, không cần cài thêm thư viện.

| PowerShell | Xem kết quả |
|---|---|
| `.\capacity\Run-Capacity.ps1` | [Giới hạn 100 và 150, 10 lần kiểm ngưỡng, 13 vòng, tình huống 106/107](capacity/README.md) |
| `.\review\Run-Review.ps1` | [24 kiểm tra quyền, version và phân trang, 30 lượt FULL so sánh lượng phản hồi](review/README.md) |
| `.\burst\Run-Burst.ps1` | [Cả lớp 107 người cùng thiếu ACK. Kiểm 16 điều kiện về dữ liệu và phân quyền, chín buổi thử qua UDP và HTTPS](burst/README.md) |
| `.\recovery\Run-Recovery.ps1` | [108 kiểm tra, sáu ca 107 người. Mạng trở lại trước khi đóng, hai sai lệch bù nhau và trường hợp phải kiểm toàn lớp](recovery/README.md) |
| `.\management\Run-Management.ps1` | [117 kiểm tra logic, 24 kiểm tra nối sổ với UDP thật qua hai đợt và khôi phục trong JVM](management/README.md) |

Các tệp evidence trong bộ thử chính, management, capacity, review, recovery và dữ liệu experiment giữ nguyên lần đo trước khi tối ưu truy vấn H2. Bộ burst lưu riêng dữ liệu trước và sau. Mã hiện tại lọc theo buổi và sinh viên ngay trên H2 với thao tác cá nhân. Các bài chạy lại có thể cho số đo thời gian khác. Giao thức và quy tắc nghiệp vụ giữ nguyên.

Để trình diễn nhanh mà không chạy thử tải, dùng demo và lệnh management. Đối chiếu management/evidence/trace.csv của B06 với management/evidence/bridge.txt của B08. B06 minh họa bốn phiên bản bằng dữ liệu dựng sẵn. B08 lấy dữ liệu từ chính Book đã chốt. Không trộn số liệu giữa hai buổi.

## Thao tác minh họa trong buổi báo cáo

1. Mở `evidence/LTM04.csv` bằng trình đọc UTF-8, giữ cột giờ ở kiểu văn bản. Cho lớp dự đoán ai có giờ gốc nếu cả hai cùng gửi lại lúc 08:10:00.
2. Chạy `.\Run.ps1 demo`. Hai luồng Java gửi qua socket thật. Đồng hồ nghiệp vụ được điều khiển để chạy lại cùng ranh giới thời gian. Việc nhìn thẻ và đếm người do trình thử mô phỏng.
3. Đối chiếu SV01 có giờ 08:09:59.000 và SV02 có cột giờ trống. Mở `build/run/evidence/audit.tsv`, đọc từ cuối lên. Lệnh MANUAL tại 08:10:28 là giờ ra quyết định. Quyết định này không sinh biên nhận UDP.
4. Nếu cần, mở LTM41.csv. Mỗi lần chạy sẽ rút ngẫu nhiên một mẫu khác. Cỡ mẫu luôn là 8 trên 40. Có 32 dòng UNCHECKED. Không dùng kết quả này để khẳng định đã kiểm hết.
5. Với mạng yếu, đọc các dòng 74–82 và 103–104 của checks.txt, các dòng của android.csv và bảng trong [phương pháp đo](docs/Do-luong.md). Khi mất cả hai kênh phải ghi chưa rõ, không tự tính vắng hay có mặt.

## Lần theo mã nguồn

| Tệp | Vai trò |
|---|---|
| [Host.java](src/ltm/Host.java) | Chứng thư tạm theo lần chạy, cổng HTTPS và vòng nhận UDP, giới hạn đọc, xử lý lỗi |
| [Auth.java](src/ltm/Auth.java) | Danh sách thử, mật khẩu đã dẫn xuất, chữ ký thiết bị, thử thách và phiên đăng nhập |
| [Book.java](src/ltm/Book.java) | Quyền theo chủ phiên, danh sách, điều kiện thời gian, ghi H2, xác minh và chốt |
| [Client.java](src/ltm/Client.java) | Gọi HTTPS, gửi gói, xác minh ACK, chờ có giới hạn và đọc lại sổ |
| [Wire.java](src/ltm/Wire.java) và [Form.java](src/ltm/Form.java) | Khung nhị phân AES-GCM và biểu mẫu UTF-8 |
| [Demo](test/ltm/Demo.java), [Check](test/ltm/Check.java), [Load](test/ltm/Load.java) | Ca trình diễn, kiểm tra, tải cố định trên máy |
| [Relay](test/ltm/Relay.java), [Guest](test/ltm/Guest.java), [Probe](android/ltm/Probe.java) | Tạo sự cố có kiểm soát, khởi chạy thử nghiệm và mã Android |

Đọc [đặc tả API và định dạng gói UDP](docs/Giao-thuc-v2.md) trước khi phát triển một client riêng. Mã thử v2 dùng H2 và AES-GCM. Các gói Python cũ không tương thích. Để gửi trực tiếp datagram UDP theo định dạng này, nhóm dùng Java client chạy ngoài trình duyệt. Trang giảng viên dự kiến chỉ dùng HTTPS.

## Ranh giới sử dụng

- Cấp tài khoản và khóa trước khi chạy. Cấu hình campus mô phỏng đơn vị xác thực và đổi máy. Mỗi tài khoản thuộc một lớp trong fixture. Chưa có kết nối ERP, quy trình đổi máy thật, SSO, thu hồi qua quản trị viên, API khiếu nại sau chốt hoặc ứng dụng giao diện hoàn chỉnh. Logic sau chốt và vai trò phê duyệt chỉ chạy trong bài thử management.
- Khóa thử, tài khoản và token nằm trong bộ nhớ. Cần hệ thống quản lý khóa, sao lưu và phân quyền file thực trước khi thử ngoài lớp. Bảo vệ CSV sau khi xuất. H2 mã hóa không bảo vệ được tệp CSV riêng.
- Mặc định tối đa 100 sinh viên mỗi phiên, 256 phiên mỗi cơ sở, 2.048 sự kiện mỗi phiên. Cấu hình thử riêng cho phép 150 sinh viên. GET /audit đọc 100 thao tác mới nhất. POST /audit-page cho phép chủ phiên đọc các trang trước. Đây là giới hạn phòng thử, chưa có sản phẩm tự động lưu trữ hoặc xóa sổ lâu ngày.
- Không dùng thời gian đo trên loopback để cam kết hiệu năng điện thoại thực. Không dùng xác thực khóa, địa chỉ IP, mã lớp hoặc vị trí để kết luận một người có mặt. Xem thêm [thư viện và nguồn](NOTICE.md).
