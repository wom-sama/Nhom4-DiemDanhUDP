# Khi nào nên xác nhận phòng?

Sau khi có check-in ticket, client đã có đủ thông tin để xin nonce của phòng. Nếu chờ ACK rồi mới bắt đầu, một ACK đến muộn có thể làm mất cơ hội lấy tín hiệu thứ hai. Hai kết quả có ý nghĩa riêng. Trên giao diện nên hiện trạng thái biên nhận và trạng thái phòng thành hai dòng cho tới khi server trả kết quả đối chiếu.

## Kiểm tra thứ tự sự kiện

Tại thư mục dự án chạy `./overlap/Run-Overlap.ps1`. Đối chiếu với [27 kiểm tra đã lưu](evidence/results.txt). Kết quả mới ghi ở `build/run/overlap/results.txt`. Dùng bộ xử lý Java, UDP và HTTPS trên loopback với dữ liệu giả. Bản này chưa nối giao diện Android hoặc web.

[PairFlow](PairFlow.java) trả về hai CompletableFuture. Nhánh tuần tự dùng thenApplyAsync để đợi gửi điểm danh xong rồi mới liên hệ trạm. Nhánh độc lập dùng hai supplyAsync chạy trên executor. Luồng gọi nhận được hai future ngay. Trong từng tác vụ, hàm nhận gói và lệnh HTTP vẫn có thể chờ. [OverlapTest](OverlapTest.java) giữ thời điểm đóng theo sự kiện để mô phỏng một giảng viên đóng buổi sát lúc mất gói. Kết quả không dùng để tính tốc độ.

| Tình huống | Tuần tự | Độc lập | Dữ liệu lưu |
|---|---|---|---|
| Mất ACK đầu, đóng trước lần gửi lại | Xin nonce bị 409 | Có xác nhận phòng khi còn mở | Hai biên nhận, giờ ban đầu được giữ |
| Mất CHECKIN đầu, đóng trước lần gửi lại | Xin nonce bị 409 | Vẫn có xác nhận phòng | Không tạo biên nhận cho hai người |
| Trạm ký sai | Không đo ở nhánh này | Yêu cầu phòng bị 403 | Vẫn có thể nhận ACK đúng |
| Hoạt động bình thường | Đủ hai kết quả | Đủ hai kết quả | Chưa xác minh ai đang dùng máy |

## Sáu cặp chạy tải riêng

~~~powershell
.\scale\Run-Scale.ps1 -People 100 -Pathway ROOM -Nodes 1 -Receiver group -Run 10
.\scale\Run-Scale.ps1 -People 100 -Pathway OVERLAP -Nodes 1 -Receiver group -Run 10
.\scale\Run-Scale.ps1 -People 10000 -Pathway ROOM -Nodes 4 -Receiver group -Run 10
.\scale\Run-Scale.ps1 -People 10000 -Pathway OVERLAP -Nodes 4 -Receiver group -Run 10
~~~

Xen kẽ thứ tự ở lần 11 rồi lặp lại như trên ở lần 12. Mỗi lệnh chạy một JVM mới. [Scale](../scale/Scale.java) triển khai cùng quan hệ trước sau bằng virtual thread. Sau /admit, OVERLAP giao tác vụ phòng cho một virtual thread riêng. ROOM đợi có kết quả gửi UDP. Cả hai dùng chung trần 64 yêu cầu HTTPS trong bộ phát và cơ chế ghi theo nhóm tối đa 32 gói. Cột ack_us là mốc biết trạng thái biên nhận của client, có thể gồm tra cứu lại. Mốc đủ hai tín hiệu là giá trị lớn hơn giữa ack_us và room_result_us. Đơn vị gốc là micro giây từ lệnh bấm chung.

| Tài khoản | Cách gọi | Trung vị p95 đến biên nhận | Trung vị p95 đủ hai tín hiệu | Tác vụ phòng bắt đầu trước khi biết biên nhận |
|---|---|---|---|---|
| 100 | Tuần tự | 0,301 s | 0,607 s | 0 |
| 100 | Độc lập | 0,311 s | 0,564 s | 100 |
| 10.000 | Tuần tự | 3,296 s | 9,267 s | 0 |
| 10.000 | Độc lập | 3,410 s | 8,999 s | 9.938–9.984 |

Đã đối chiếu theo người và lớp trong 60.600 lượt tài khoản. Cả 12 lượt đều đủ hai tín hiệu. Chưa thể hứa giảm thời gian cho từng người. Nhánh độc lập có trung vị p95 tới biên nhận cao hơn, có thể do các lệnh cùng chờ tài nguyên. Ở cỡ lớn, trung vị số người đủ cả hai tín hiệu trong 7,3 giây là 3.777 và 3.747. Thời điểm đóng là lý do đáng cân nhắc hơn mức chênh về tốc độ. Chưa đo khi dùng điện thoại thật, trạm thật hay Wi-Fi lớp.

Đọc [trials.csv](evidence/trials.csv) để thấy từng lượt và SHA-256 của hai tệp CSV nén tương ứng. [profiles.csv](evidence/profiles.csv) là tổng hợp ba lần của từng cấu hình. Bộ này tách hẳn khỏi [60 lượt gốc](../scale/README.md). Trên thiết bị thật nên cho phép người dùng kiểm tra quyền mạng nội bộ, khôi phục từng trạng thái và báo lỗi độc lập.
