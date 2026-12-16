# Khi cả lớp phải tra lại qua HTTPS

Đây là phép thử bổ sung về đường khôi phục ở slide 21, với 107 sinh viên giả. Server và client vẫn dùng Java, HTTPS, UDP và H2 trên cùng một máy. Chạy trong PowerShell từ thư mục gốc với JDK 21 trở lên.

~~~powershell
.\burst\Run-Burst.ps1
~~~

Lệnh dùng thư viện H2 đã có, giới hạn heap 192 MiB, không cần mạng Internet hay máy ảo. Mỗi nhóm chờ ba lần gửi thật nên có thể mất vài phút. Nhận đủ “PASS 16 row-scope checks” và “PASS 9 groups of 107” rồi đọc `build/run/burst`. Không lấy kết quả cũ nếu lệnh dừng giữa chừng.

## Vì sao phải sửa

Bản cũ trả đúng dữ liệu cá nhân qua HTTPS. Khi xử lý từng người, truy vấn nối roster với receipts lấy toàn bộ buổi rồi Java mới tìm người cần đọc. [RowScope.java](RowScope.java) đo số dòng trả lại cho JDBC bằng thống kê H2. Trước khi sửa, kiểm tra đầu tiên dự kiến một dòng nhưng nhận hai ở lớp hai người.

Bản mới dùng điều kiện đồng thời theo mã buổi và sinh viên. Với GET /me, POST /appeal và POST /proof, server lấy danh tính từ phiên truy cập đã kiểm tra. Với POST /review, chỉ giảng viên phụ trách được chọn sinh viên trong buổi. Câu SQL dùng tham số. Lấy bảng, lấy mẫu, chốt và xuất CSV vẫn cần danh sách đầy đủ. Đếm lại chỉ cần tổng số người. Không thay đổi packet format, thời hạn, retry, quyết định, quyền hoặc cơ chế commit.

16 kiểm tra bao gồm tra cứu có và không có giờ, truy vấn sai người, sai vai trò, giảng viên khác, phạm vi từng thao tác, sổ đã chốt và hai buổi có thành viên trùng nhau. Khi người gọi bị từ chối trước bước đọc, truy vấn nối hai bảng phải có số lần gọi bằng 0. Các kiểm tra này cũng đối chiếu dữ liệu trả về. Xem [log kiểm tra](evidence/rows.txt).

## Cách đo

1. [Burst.java](Burst.java) mở một H2 mới và dùng cấu hình thí nghiệm tối đa 150 người. Mỗi sinh viên có khóa riêng và phiên HTTPS riêng. Mỗi buổi có 107 người, mở 90 giây, cùng chọn SAMPLE và khai báo đếm đủ 107 người. Dùng một lớp cho từng kịch bản sau.
2. A bỏ toàn bộ ACK UDP. U bỏ toàn bộ CHECKIN. M có 54 máy thuộc A và 53 máy thuộc U. Hai relay chỉ xử lý loopback do bài thử tạo, không chuyển phản hồi UDP nào cho client. HTTPS vẫn hoạt động. Biên nhận, nếu có, đi từ CHECKIN đến Book thật.
3. Mỗi kịch bản có một buổi làm nóng với hậu tố 0 và hai buổi đo với hậu tố 1, 2. Mỗi buổi có 107 lượt mới với cùng điểm xuất phát cho các luồng gửi, sau khi cấp check-in ticket. Không tạo 107 máy ảo. Tối đa ba lần gửi một yêu cầu, chờ 1, 2, 4 giây cộng 0–100 ms ngẫu nhiên mỗi lần. Cả ba lần thiếu ACK thì đọc GET /me. Đây là nhiều request đến trong một khoảng ngắn, không có nghĩa 107 truy vấn JDBC chạy song song.
4. Mỗi kết quả được so trực tiếp với khóa và timestamp trong H2 trước khi đóng. FOUND_HTTPS cần đúng giờ đã lưu. NEEDS_REVIEW chỉ có nghĩa chưa thấy giờ. Nếu HTTPS cũng lỗi, kết quả phải để UNCERTAIN, không tính vắng hay có mặt. Thử nghiệm dừng sau chọn mẫu, không tự điền kết quả xác minh.
5. `join_rows` là tổng số dòng do truy vấn nối hai bảng trả về cho JDBC trong khoảng đo. Nó khác số dòng vật lý đã đọc trên ổ, số byte HTTPS, tổng số câu SQL và số biên nhận trong DB. `join_ms` là thời gian tích lũy của truy vấn này theo H2, không đo thời gian chờ monitor hay tổng thời gian xử lý. `db_open_bytes` là dung lượng tệp .mv.db tại một mốc sau chọn mẫu, cơ sở dùng chung trong chín buổi. Không coi là mức đỉnh.
6. `elapsed_us` đo từ đầu Client.send đến khi có kết quả sau ba cửa sổ chờ và tra HTTPS, không tính cấp ticket, ghi lại số đo, đóng hoặc đối chiếu. p95 từng buổi là giá trị thứ 102 trong 107 số tăng dần. Thời gian thay đổi theo máy, tải và jitter. Cả hai lần dùng cùng cấu hình, chạy bản cũ trước bản mới. Đây là kiểm chứng thay đổi số dòng và tính đúng, không phải phép đo tốc độ giữa hai sản phẩm.


## Kết quả với 107 người

Bỏ đợt làm nóng của từng kịch bản. Mỗi bản có 642 lượt tra trên sáu buổi đo, 1.926 lần gửi UDP. Cả trước và sau khi sửa, số đo đều có 322 lượt tìm lại được giờ, 320 lượt cần đối chiếu và 0 lượt UNCERTAIN. Không có lần trả nhầm giờ hoặc ghi trùng trong các buổi này.

| Kịch bản | Mỗi buổi tìm được giờ | Không có giờ | Chế độ sau khi chọn mẫu |
|---|---:|---:|---|
| Q107A, mất tất cả ACK | 107 | 0 | SAMPLE |
| Q107M, mất ACK và mất gói gửi ở hai nhóm khác nhau | 54 | 53 | FULL |
| Q107U, tất cả CHECKIN bị chặn | 0 | 107 | FULL |

| Thước đo trong sáu buổi | Trước khi sửa | Sau khi sửa |
|---|---:|---:|
| Số lượt GET /me mỗi buổi | 107 | 107 |
| Số dòng từ truy vấn nối bảng trả cho Java mỗi buổi | 11.449 | 107 |
| Trung vị của thời gian truy vấn tích lũy mỗi buổi theo H2 | 0,9403 ms | 5,2252 ms |
| Khoảng p95 tính riêng từng buổi, giây | 7,243–7,255 | 7,226–7,249 |
| Tệp H2 lớn nhất tại các mốc đo | 5.459.968 byte | 5.488.640 byte |

Lợi ích chắc chắn trong thí nghiệm này là giảm dữ liệu đưa từ H2 lên Java và tránh nạp thông tin của bạn cùng lớp khi chỉ tra một sinh viên. Thời gian do H2 ghi cho truy vấn nối bảng lại tăng trong bộ mẫu. Thời gian đó chưa gồm chi phí duyệt danh sách trong Java. Chưa tách tác động của cache, lịch chạy các luồng và JIT. Dung lượng tệp tại mốc lớn nhất cũng cao hơn 28.672 byte. Không dùng kết quả này để tuyên bố tiết kiệm RAM, ổ đĩa hay tăng tốc chung. Chờ ba lần gửi vẫn chiếm phần lớn thời gian.

Nếu UDP không dùng được cả lớp, riêng việc đọc /me không tạo được giờ cho bất kỳ ai. Khi ấy giảng viên phải đối chiếu, không tự ghi vắng. Cấu hình [Campus](../campus/README.md) đã thử kênh ghi riêng /deliver qua HTTPS khi còn hạn. Dữ liệu burst chỉ dùng cơ chế GET /me để tra cứu sau khi gửi.

### Đối chiếu dữ liệu

- Dữ liệu trước sửa gồm [tổng hợp](evidence/before-groups.csv) và [từng sinh viên](evidence/before-times.csv). Dữ liệu sau sửa gồm [tổng hợp](evidence/after-groups.csv) và [từng sinh viên](evidence/after-times.csv).
- [Thay đổi Book.java](evidence/query-change.diff) cho biết hai câu truy vấn và vị trí sử dụng. SHA-256 của Book.java trước thay đổi là `93221b7e39912b8eeeb324cd6d2000431964f928b5c5e65af1ef7f3b1fd24413`, sau thay đổi là `5ea943f8ff46d6ca9453dbd93667117bf4ddaf602fda43ef84ac33a331d7b0b9`. Đây là hai phiên bản lịch sử. Mã hiện tại đã bổ sung hỗ trợ trường học và ghi theo nhóm. Mốc đối chiếu mới xem scale/evidence/versions.csv. Không ghép dữ liệu của hai lần chạy để tính phần trăm cải thiện.
- Trong CSV, `ack_hidden` và `blocked` đếm client theo đường truyền thử đã phân công. `attempts` là số lần client gửi UDP. `db_rows` đếm biên nhận riêng của buổi. `me_epoch_ms` và `db_epoch_ms` là giá trị trả về và giá trị kiểm chứng trực tiếp trong H2, bằng 0 khi chưa có giờ. Các ca dùng đồng hồ hệ thống nên không so thời điểm tuyệt đối giữa các lần chạy.
