# Tái hiện bài thử trên một máy

Quay về [trang chính](../README.md) hoặc [mở hướng dẫn đọc code](../docs/Bao-ve-code.md). Lệnh bên dưới chạy tại thư mục gốc. Toàn bộ tài khoản và đầu vào do nhóm tạo. Hệ thống chỉ có giảng viên và sinh viên. Nguồn Wi‑Fi là dịch vụ kỹ thuật giả lập.

## Chọn một bài thử

```powershell
.\classroom\Run-Classroom.ps1 demo
.\classroom\Run-Classroom.ps1 zone
.\classroom\Run-Classroom.ps1 wifi
.\classroom\Run-Classroom.ps1 cohort
.\classroom\Run-Classroom.ps1 roundtrip
.\classroom\Run-Classroom.ps1 all
```

- `demo` in hành trình LTM04 và LTM05. `network` chạy cùng luồng có thêm xác nhận của test. [Bản ghi minh họa](evidence/trace.csv) dùng đồng hồ mô phỏng cho giờ điểm danh và bộ đếm thực cho thời gian xử lý.
- `zone` thử chữ ký, hình học, thời hạn, thay thiết bị, hàng chờ hỗn hợp và [năm mức sai số](evidence/zone-grid.csv). `wifi` mở hai server HTTPS loopback, sử dụng UDP giữa client và ứng dụng, H2 cho sổ, kiểm [sáu lớp](evidence/zone-sockets.csv).
- `cohort` chạy lại [tám lớp cũ và 23 lớp đối chứng](evidence/replay.csv). Nhãn đúng sai chỉ ở bộ chấm. `roundtrip` chạy [ba loạt của cùng tám lớp](evidence/roundtrip.csv) qua socket, phân biệt hỗ trợ trước và sau khi ngừng nhận.
- `review` kiểm thời hạn và xử lý mâu thuẫn. `proof`, `boundary`, `observations` kiểm xác nhận và kênh lấy dữ liệu. `ledger`, `teaching`, `term` kiểm quy tắc sổ và lớp học. `stagger` kiểm nhịp thử lại trong client mô phỏng. `all` chạy các bộ thử chính và một lượt load 100 người. Các lệnh Android và tải lớn tách riêng.
- [Android](mobile) có mẫu thử khóa và BiometricPrompt. Cần môi trường giả lập riêng, Android SDK và cấu hình kiểm thử phù hợp. [Dấu mốc lần thử trước](evidence/phone.txt), [thêm vân tay sau](evidence/changed.txt) và [có vân tay từ trước](evidence/preexisting.txt) không phải kết quả mới trên điện thoại thật.

Chỉ đọc kết quả khi lệnh kết thúc thành công. Tệp cũ có thể còn trong `build/run/classroom` nếu quá trình gián đoạn. Mốc đo trong `evidence` được chọn có chủ đích và không bị script ghi đè.

## Đọc từng trường hợp Wi‑Fi

| Ca | Phản hồi ban đầu | Kết quả |
|---|---|---|
| CLEAR | Đủ 100 lượt | Không gọi ai |
| OUTSIDE | AP bị gán nhầm phòng, vùng đo thứ hai nằm ngoài | 99 lượt qua, 1 lượt cần giảng viên xét |
| BORDER | Một vùng sai số chạm ranh giới | Lượt đó xác nhận lại, đủ 100 giờ cũ |
| RECOVER | 100 lượt thiếu phép đo | Nguồn phục hồi, 100 lượt xác nhận bổ sung |
| OUTAGE | 100 lượt thiếu phép đo kéo dài | Không tự gọi cả lớp, không chốt |
| BOTH_WRONG | AP và vị trí cùng khớp nhầm | Một ca lọt, dù đủ hai chữ ký |

Phòng giả lập 12 × 10 m. Dữ liệu định vị có tâm, sai số và ba mốc AP khác nhau. Tình huống OUTSIDE dùng x = 14,5 m, y = 5 m, bán kính 1 m. Tọa độ do nguồn mô phỏng đưa vào, **không có phép đo sóng thực tế**. Khi thử 100 tâm ghế chia đều, bán kính 1 m cho 64 vị trí qua và 36 vị trí chờ. Với bán kính 5 m, đường kính đã bằng cạnh ngắn, không có điểm nào nằm trọn mà không chạm tường.

`WAIT_NETWORK` giữ giờ. Chỉ dẫn `REMEASURE` đề nghị lấy quan sát mới nếu có thể. `WAIT_SOURCE` chờ nguồn hoặc độ chính xác tốt hơn. `REVIEW` chỉ tới trường hợp đã có mâu thuẫn được ghi. Trạng thái `PENDING` cần xét riêng. Mất câu trả lời xác nhận thì `GET /detail` đối chiếu mã buổi và giờ cũ. Mất ACK gói ghi nhận thì `GET /me` trước khi cân nhắc gửi cùng gói bằng HTTPS.

[Định dạng tham khảo của Cisco Meraki](https://developer.cisco.com/meraki/scanning-api/3-0/) có thông tin vị trí và độ bất định. [Tổng quan của hãng](https://developer.cisco.com/meraki/scanning-api/overview/) mô tả cơ chế gửi dữ liệu theo đợt. Nhóm tự thiết kế định dạng ký theo nonce, hạn 5 giây và cách đối chiếu. Chưa xác nhận mạng trường có API tương đương. Không thể thay dữ liệu thiếu bằng SSID, IP chung hoặc tọa độ do sinh viên tự khai.

## Tải và cấu hình

[.env.example](../.env.example) chỉ dùng cho lệnh `load`. Tham số đã truyền ghi đè biến tiến trình, rồi mới đến tệp `.env` cục bộ và mặc định. [LoadConfig.ps1](LoadConfig.ps1) chỉ nhận giá trị thuộc danh sách cho phép, từ chối khóa lặp, khóa lạ, chuỗi lệnh và cấu hình một lớp có nhiều Host. Có thể chạy [test-settings.ps1](audit/test-settings.ps1) trong bản clone sạch chưa có `.env` riêng.

| Tên | Giá trị | Ý nghĩa |
|---|---|---|
| LTM_LOAD_PEOPLE | 100 hoặc 10000 | Một lớp hoặc 100 lớp, 100 client/lớp |
| LTM_LOAD_NODES | 1, 4, 8 | Số Host trong cùng JVM. Một lớp dùng 1 Host |
| LTM_LOAD_NETWORK | FAST, WAIT80, PAIR80, PACED80, RETRY80 | Trả ngay, trễ 80 ms, giữ cặp, hẹn giờ hoặc hẹn giờ kèm thử lại |

Các giá trị `80` chỉ độ trễ bổ sung tại nguồn dữ liệu mô phỏng. WAIT80 xin nonce ngay. PAIR80 giữ một suất của bộ phát qua hai yêu cầu. PACED80 xếp lượt xin nonce cách nhau 25 ms trên mỗi Host. RETRY80 thêm tối đa hai lần `/confirm` khi còn hạn và chỉ gặp lỗi chờ phù hợp. Không kéo dài nonce. Đơn vị đo là một lượt có đủ dữ liệu gốc. Chưa tính thời gian đăng nhập hay đặt tay. Tối đa 64 yêu cầu HTTPS đang chờ trên toàn bộ bộ phát. 10.000 client tạo ra tải lớn trên một máy, không đại diện cho 10.000 điện thoại.

```powershell
# Kiểm bảng công khai bằng Python 3
python classroom/audit/verify-pacing.py

# Tùy chọn tái lập 24 lượt chạy có độ trễ. Cần đủ cổng loopback, bộ nhớ và thời gian.
foreach ($nodes in 1,4,8) {
    $people = if ($nodes -eq 1) {100} else {10000}
    foreach ($network in 'WAIT80','PACED80','RETRY80') {
        if ($nodes -eq 8 -and $network -eq 'WAIT80') {continue}
        foreach ($i in 1,2,3) {
            .\classroom\Run-Classroom.ps1 load -People $people -Nodes $nodes -Network $network -Run $i
        }
    }
}
python classroom/audit/verify-pacing.py build/run/classroom
```

Khi nhận thư mục dữ liệu thô, chương trình đọc các bản ghi CSV nén theo client và bảng tổng kết, tính lại p95 theo thứ hạng gần nhất, kiểm giờ, số lớp, số dòng và số lần gửi lại. Mỗi cấu hình dùng trung vị của ba p95, gồm cả phản hồi lỗi. Kết quả mới ở `build/run/audit/zone-load.csv`. Dữ liệu thô được giữ ở máy thử, không đưa lên GitHub.

[Bảng 24 lần](evidence/zone-load.csv) và [24 lần kiểm lại](evidence/zone-repeat.csv) thuộc hai loạt kiểm vùng có hai chữ ký. Xem [cách đối chiếu](REVISION.md). [Bảng 15 lần trước](evidence/pacing/summary.csv) và [loạt ghép cặp](evidence/delays.csv) là các mốc độc lập, giữ để so đọc báo cáo. Hiệu năng thay đổi theo tải nền. Không dùng tỷ lệ phản hồi lỗi để suy diễn nguyên nhân của mọi HTTP 403.
