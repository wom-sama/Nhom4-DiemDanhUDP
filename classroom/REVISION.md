# Từ biên nhận đến kết quả cuối

Đây là lab Java. Các dịch vụ, đồng hồ nghiệp vụ, tài khoản và quan sát Wi-Fi đều phục vụ kiểm thử. Bản thử không truy cập hệ thống của nhà trường. Chỉ giảng viên và sinh viên có vai trò thao tác.

## Mỗi mốc trả lời một câu hỏi

- **Có biên nhận chưa?** CHECKIN có mã ticket và mã yêu cầu. Ghi theo cặp buổi và người học. Trả ACK thành công sau khi commit H2. Nếu hết lượt chờ UDP hoặc thời gian còn lại quá ít, client tra GET /me. Sổ trống, buổi mở và còn hạn mới thử POST /deliver một lần, cùng frame. Kiểm ACK đã xác thực, mã ticket, mã yêu cầu và kết quả. Không lấy giờ máy làm bằng chứng.
- **Server đã xử lý gói chưa?** Khi giảng viên đóng thủ công, Host chụp số gói đã nhận vào hàng trên Host ấy. Một luồng ghi xử lý theo FIFO. Lệnh đóng đợi tới mốc đó, tối đa 2 giây, rồi mới dùng chung khóa Book. Nếu timeout, lệnh trả 503 và không tự đóng. Gói vẫn trên đường, bị bỏ do đầy hàng, hết hạn trước khi xử lý hay buổi tự hết giờ không được bảo đảm ghi. Hàng đợi chung có thể khiến một lớp phải chờ lớp khác. Đếm gói được xử lý khác với đếm bản ghi thành công.
- **Có đủ bằng chứng ban đầu?** Nonce tối đa 15 giây. Server xác minh chữ ký sử dụng khóa thiết bị và câu trả lời có chữ ký từ nguồn mạng. Chỉ dùng quan sát không sớm hơn biên nhận, không đến từ tương lai và mới tối đa 5 giây. Nguồn trống, vùng chung hoặc chữ ký không tin cậy vẫn chờ. Quan sát tin cậy ở đúng một vùng khác ghi dấu mâu thuẫn. Lần sau khớp vẫn phải đối chiếu. Sau 90 giây từ biên nhận, kể cả khi hai tín hiệu vừa khớp, cũng phải đối chiếu. Chính xác 90 giây được xử lý tự động nếu đủ các điều kiện khác. Đây là ngưỡng lab. Mạng chậm hoặc người khuyết tật cần thêm thời gian có thể làm tăng số ca cần trợ giúp.
- **Ai được chốt?** Giảng viên phụ trách xem từng dòng ngoại lệ. Dòng PENDING hoặc chưa xử lý chặn FINAL. Đóng buổi chuyển sang REVIEW. Chỉ được mở /retry một lần trong 120 giây đầu sau đóng, với cửa sổ 60 giây cho những dòng đã nhận giờ và chưa kết luận. Không nhận CHECKIN mới, không xóa giờ, không tự tính vắng.

### Hai số trên bảng tổng hợp

pending là số học viên chưa có kết luận. appeals chỉ tính người đã gửi phản ánh và còn chờ giải quyết. Dòng bị giữ do thiết bị hoặc vùng mạng không tự làm tăng số phản ánh. Nếu đã có mâu thuẫn vùng được ký, không thể dùng /batch để bỏ qua việc kiểm tra riêng, kể cả trước khi sinh viên thử lại. Một dòng bị từ chối thì các thay đổi khác trong lô cũng được hoàn tác.

## Dựng lại tám tình huống

[Chi tiết từng lượt](evidence/revision/roundtrip-users.csv) · [Ba loạt theo lớp](evidence/revision/roundtrip.csv) · [37 kiểm tra riêng](evidence/revision/review.txt)

Cùng 794 trường hợp qua hai chặng HTTPS và UDP trên loopback. Mỗi loạt có 786 trường hợp hợp lệ và tám ca hộ có tín hiệu thiếu. Tám ca gồm bốn thiết bị đúng vùng nhưng không ký được và bốn thiết bị ký được nhưng ở ngoài vùng. Đây là ba lần dựng lại cùng tập, không phải ba mẫu người độc lập.

| Loạt | Thời điểm xác nhận lại | Chờ ban đầu | Cần gặp | Giờ thay đổi |
|---|---|---:|---:|---:|
| BASE | Đủ dữ liệu ngay với người hợp lệ | 8 | 8 | 0 |
| LATE | Sau 100 ms, buổi còn mở | 32 | 8 | 0 |
| REVIEW | Đã đóng, gọi /retry, cấp nonce mới sau 100 ms | 32 | 8 | 0 |

Mốc 100 ms là thời gian của đồng hồ kịch bản. Số dòng chờ giảm không đo thời gian lao động của giảng viên. [Đối chứng](evidence/replay.csv) vẫn có hai ca nhận nhầm khi bản đồ Wi-Fi gán sai vùng duy nhất hoặc vân tay khác đã đăng ký trước khi tạo khóa. Nếu hai tín hiệu nhìn giống hệt người thật, quy tắc này không tự phân biệt được. Khi nguồn mạng ngừng toàn bộ, có thể phải hoãn chốt cả lớp.

## Điều tiết lúc nhiều lớp cùng gửi

Mỗi lượt lấy ticket, gửi UDP, nhận biên nhận rồi mới xin nonce. Bộ phát giới hạn **64 yêu cầu HTTPS đồng thời** trên toàn máy, trả suất giữa hai API. Mỗi Host dùng một sổ H2 riêng trên cùng JVM. Mỗi nguồn quan sát trễ thêm 80 ms. Đã đăng nhập, chưa đo thao tác thật của con người.

WAIT80 xin nonce ngay. PACED80 do server hẹn thời điểm xin nonce cách nhau 25 ms trên mỗi Host khi cấp ticket. Client vẫn gửi CHECKIN ngay. Xin nonce sớm bị trả 429. Mốc đặt trước xa hơn 80 giây bị từ chối với 503. Không kéo dài thời hạn nonce. Điều tiết là cấu hình thử của LoadTest, không tự bật cho mọi client.

| Cấu hình | Số lượt | Đủ tín hiệu | p95 biên nhận | p95 phản hồi xác nhận |
|---|---:|---:|---:|---:|
| 100 người, một Host, WAIT80 | 300 | 300 | 0,31 s | 2,54 s |
| 100 người, một Host, PACED80 | 300 | 300 | 0,31 s | 2,47 s |
| 100 lớp, bốn Host, WAIT80 | 30.000 | 7.247 | 3,15 s | 22,14 s |
| 100 lớp, bốn Host, PACED80 | 30.000 | 30.000 | 3,35 s | 61,30 s |
| 100 lớp, tám Host, PACED80 | 30.000 | 29.998 | 3,66 s | 34,06 s |

[15 lượt chạy](evidence/pacing/summary.csv) · Mỗi cấu hình dùng trung vị của ba p95 tính từ lúc phát lệnh chung, gồm cả phản hồi lỗi. 22.753 phản hồi HTTP 403 của WAIT80 không chứng minh tất cả đều do một nguyên nhân. Hai trường hợp còn chờ với tám Host trả WAIT_NETWORK. 90.600 lượt đều giữ giờ, không ghi trùng, không sai lớp. Một số bài khác chạy cùng máy nên không dùng thời gian này làm cam kết. Chưa thử cụm server vật lý, mất điện hay Wi-Fi thật.

## Chạy lại từ thư mục gốc

~~~powershell
.\classroom\Run-Classroom.ps1 review
.\classroom\Run-Classroom.ps1 roundtrip
.\classroom\Run-Classroom.ps1 all
.\classroom\Run-Classroom.ps1 load -People 10000 -Nodes 4 -Run 1 -Network PACED80
python classroom/audit/verify-pacing.py
~~~

Ba lệnh đầu chạy độc lập, all đã bao gồm hai lệnh trước. Lệnh load riêng cần tài nguyên cho 10.000 socket cục bộ. Dùng -Run 1, 2, 3 cho từng cấu hình. Thời gian có thể thay đổi. Python 3 đọc bản đo đã lưu, không cần cài thư viện ngoài. Để kiểm số liệu vừa tự chạy đủ 15 lượt, truyền thêm đường dẫn build/run/classroom cho script Python. Số liệu công bố giữ trong evidence, bản chạy mới nằm trong build. Các thư mục ngoài classroom lưu cả những thí nghiệm cũ để đối chiếu, không dùng logic kiểm cả lớp làm luồng chính.
