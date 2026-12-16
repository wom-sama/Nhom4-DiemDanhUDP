# Điểm danh qua UDP · Nhóm 4

Một sinh viên quét QR, điện thoại gửi gói, server đã ghi giờ nhưng phản hồi biến mất. Khi bấm lại, có mất giờ cũ không? Dự án Java này cho chạy chính tình huống ấy, sau đó thử một điện thoại ở phòng bên vẫn bắt được Wi‑Fi của lớp.

**[Mở đúng hàm khi bảo vệ](docs/Bao-ve-code.md)** · [Mã Java](src/main/java/ltm) · [Ca kiểm thử](src/test/java/ltm) · [Cách đọc kết quả](classroom/README.md)

## Chạy trên Windows

Cần JDK 21 trở lên, có cả `java` và `javac`. Mở PowerShell ở thư mục gốc của dự án. Hai thư viện H2 và ZXing đã kèm [nguồn gốc và mã kiểm tra](NOTICE.md).

```powershell
.\Chay-demo.cmd
.\Chay-demo.cmd wifi
```

- **Demo gói tin** chạy LTM04 và LTM05. Tìm hai gói cùng mã băm rút gọn, so giờ trước và sau khi mất ACK. ACK là phản hồi của ứng dụng cho biết kết quả ghi nhận.
- **Demo Wi‑Fi** chạy sáu lớp giả lập, mỗi lớp 100 sinh viên. Xem `OUTSIDE` để tìm đúng một trường hợp cần đối chiếu và `OUTAGE` để thấy sổ chưa thể chốt. `BOTH_WRONG` cố ý giữ một ca lọt để nhóm trình bày giới hạn.

Hai lệnh khởi động client, server Java và H2 trên loopback rồi kết thúc. Chạy bằng dòng lệnh có thể thêm `--no-pause`. Kết quả mới nằm trong `build/run/classroom/`. Không cần tài khoản trường, máy ảo, mạng trường hoặc tệp `.env`.

## Đi theo một lượt điểm danh

1. [Giảng viên hiển thị mã buổi](src/main/java/ltm/Admission.java). QR hoặc mã bốn số xác định đợt đang mở. [Java cấp check-in ticket](src/main/java/ltm/Book.java#L525) qua HTTPS cho đúng người và buổi.
2. [Client](src/main/java/ltm/Client.java#L107) gửi [CHECKIN 62 byte](src/main/java/ltm/Wire.java#L33). [Server](src/main/java/ltm/Host.java#L122) nhận qua UDP, [ghi H2 rồi mới tạo ACK](src/main/java/ltm/Book.java#L775). Gửi lặp trả lại giờ gốc.
3. [Xác minh lượt](src/main/java/ltm/Classroom.java#L124) bằng chữ ký trên máy và dữ liệu Wi‑Fi mô phỏng. [WifiZone](src/main/java/ltm/WifiZone.java#L33) kiểm vùng sai số so với mặt bằng. [Sổ](src/main/java/ltm/Book.java#L655) tách dòng có mâu thuẫn khỏi dòng đang đợi dữ liệu.

**Giới hạn.** Có biên nhận và đủ tín hiệu là hai kết quả riêng. Chữ ký xác thực nguồn, không đảm bảo phép đo đúng hoặc người cầm máy là chủ tài khoản. Chưa có khảo sát sóng thật tại trường. Nếu cả nguồn ngừng hoạt động, hệ thống hoãn chốt. Đây là backend và bộ thử, giao diện toàn ứng dụng thuộc phần thiết kế.

## Cấu hình và kiểm thử

```powershell
# Chạy các bộ kiểm thử độc lập trên máy, không bao gồm Android và tải lớn.
.\classroom\Run-Classroom.ps1 all

# Tùy chọn cho chế độ load. Chỉ tạo một lần, không ghi đè cấu hình riêng.
if (!(Test-Path .env)) { Copy-Item .env.example .env }
.\classroom\Run-Classroom.ps1 load -People 100 -Nodes 1 -Network RETRY80
```

[.env.example](.env.example) chứa ba giá trị thử tải. Thứ tự ưu tiên từ cao xuống thấp là tham số dòng lệnh, biến môi trường của tiến trình, `.env` rồi mặc định. [.gitignore](.gitignore) loại `.env`, dữ liệu H2, khóa, tệp build và log. Các khóa thử được tạo khi chạy. Không điền mật khẩu thật vào cấu hình này.

## Bản đồ thư mục

- [src/main/java/ltm](src/main/java/ltm) chứa giao thức, xác thực, API, client và sổ điểm danh.
- [src/test](src/test) chứa điểm vào demo, kiểm thử, dữ liệu tổng hợp. Có thể biên dịch mã chính riêng.
- [classroom](classroom) chứa lệnh chạy, thử Android riêng và bảng kết quả gọn.
- [docs](docs) chứa hướng dẫn đọc code theo câu hỏi. [lib](lib) chứa hai thư viện để chạy ngoại tuyến.

[Bản lưu thí nghiệm cũ](https://github.com/wom-sama/Nhom4-DiemDanhUDP/tree/edb130bc025a58b3a760deb2c8184639fe2b1729) giữ nhật ký và các phương án lịch sử. Để chỉ lấy phiên bản hiện tại, dùng `git clone --depth 1 https://github.com/wom-sama/Nhom4-DiemDanhUDP.git`.
