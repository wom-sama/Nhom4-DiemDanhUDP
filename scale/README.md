# Đồng bộ, bất đồng bộ và thử tải

## Chạy từng trường hợp

PowerShell tại thư mục dự án, JDK 21 trở lên. Chỉ định cấu hình cố định, không có tham số địa chỉ bên ngoài. Bộ thử đã chạy trên JDK 25.0.1, 20 bộ xử lý logic, tối đa 16 luồng lập lịch virtual thread, một JVM cho mỗi lần chạy, -Xmx768m. Phép thử lớn mở 10.000 UDP socket tạm thời. Nên chạy tuần tự, đóng các tác vụ thử tải khác trước khi so tốc độ.

~~~powershell
.\scale\Run-Scale.ps1 -QueueTest
.\scale\Run-Scale.ps1 -People 100 -Pathway PRESS -Nodes 1 -Receiver single
.\scale\Run-Scale.ps1 -People 10000 -Pathway READY -Nodes 1 -Receiver queue
.\scale\Run-Scale.ps1 -People 10000 -Pathway PRESS -Nodes 4 -Receiver group
.\scale\Run-Scale.ps1 -People 10000 -Pathway ROOM -Nodes 4 -Receiver group -Run 4
~~~

- [13 kiểm tra về khóa và ghi bền](evidence/queue.txt) gồm thử ép tràn hàng đợi, hết hạn lúc chờ, lỗi SQL ở dòng thứ hai, gói trùng, sai tag, rollback và mở lại sổ.
- Mỗi lượt có một thời điểm bấm chung, một virtual thread và một UDP socket thật cho mỗi sinh viên. Các lớp có giảng viên, danh sách, mã và quyền riêng. Đăng nhập qua bộ phát hành mô phỏng trước khi bắt đầu tính. Tạo H2, chứng thư, khóa, socket và nạp lớp trước mốc bấm. Khởi động đường HTTP bằng một GET có xác thực cho mỗi node. Không làm nóng riêng đường ghi UDP. Dùng 127.0.0.1 trong một máy. Dữ liệu thời gian thiết bị thật và mạng trường chưa được đo.
- READY cấp trước toàn bộ check-in ticket với đồng hồ nghiệp vụ tạm giữ nguyên. Khi mở cổng đồng loạt, đồng hồ chạy theo thời gian thực trôi qua. Mô hình này cố ý dồn datagram đến server. PRESS lấy ticket qua HTTPS sau mốc chung. ROOM dùng QR đã giải mã, lấy ticket, gửi CHECKIN rồi mới lấy nonce, ký, liên lạc trạm UDP và nộp hai chữ ký qua HTTPS. Lớp trong ROOM dùng ASSISTED. Không có thời gian mở camera hoặc xác minh thẻ thật trong phép đo.
- Có tối đa 64 lệnh HTTP đang thực hiện **trên cả bộ phát**, dùng Java HttpClient, HTTP/1.1 qua TLS 1.3, cho phép tái sử dụng kết nối. Mốc bắt đầu chung tính cả thời gian chờ đến lượt. Đây là 10.000 người dùng logic còn phiên đăng nhập, không phải 10.000 TLS handshake hoặc 10.000 máy trên một AP. Cửa sổ mã lớp 30 giây, ticket tối đa 10 giây, nonce phòng tối đa 15 giây tính **từ lúc cấp**. Khi cần, GET /me cũng chịu giới hạn 64. Tối đa ba lượt gửi UDP với ba khoảng chờ 1, 2, 4 giây cộng 0–100 ms mỗi khoảng.
- Nodes là số bộ Host, Auth, Book, H2 trong cùng JVM. Mỗi lớp gắn với một node theo số thứ tự lớp mod số node. Với 100 lớp và bốn node, mỗi node giữ 25 lớp. Client biết trước đúng cổng HTTP và UDP. Không có cân bằng tải từ Internet, bản sao nóng, chuyển vùng hoặc đồng bộ giao dịch qua nhiều máy. Các khóa phải được cấp và định tuyến nhất quán ở nơi triển khai.
- single nhận, kiểm, ghi và phản hồi nối tiếp. queue tách luồng đọc khỏi một luồng ghi cho mỗi node. ArrayBlockingQueue chứa tối đa 4.096 phần tử, đầy thì đếm và bỏ (offer), không ACK giả. group dùng cùng hàng đợi nhưng rút tối đa 32 gói đã có sẵn, không chờ cho đầy. Mỗi gói vẫn kiểm tag, trạng thái, danh tính, Request ID, hạn và khóa duy nhất. Commit toàn nhóm xong mới tạo ACK. Nếu H2 lỗi thì rollback nhóm, không trả ACK thành công. Cần cân nhắc nhiều người phải thử lại khi một giao dịch lỗi.
- Book đồng bộ các lệnh cùng sổ bằng synchronized. H2 dùng một connection cho một node, WRITE_DELAY=0, CIPHER=AES. Host HTTPS dùng ThreadPoolExecutor có 4 luồng lõi, hàng đợi 64 và tối đa 8 luồng worker. Khi quá tải, CallerRunsPolicy khiến luồng giao việc trực tiếp chạy tác vụ. Đây là cơ chế khác với giới hạn 64 lệnh ở client. Hàng đợi UDP cũng độc lập. Đọc DatagramSocket.receive là thao tác chờ. Ứng dụng có thể xử lý bất đồng bộ bằng cách giao thao tác này cho luồng khác.

## Đọc số liệu

[Rút gọn theo cấu hình](evidence/profiles.csv) · [60 lượt chi tiết](evidence/runs.csv) · [mã nguồn đã đo](evidence/versions.csv) · [chẩn đoán trước thử chính](evidence/diagnostic.csv).

Số sau cùng trong tên là số lần chạy. Mỗi cấu hình có 3 lần chạy bằng JVM mới. Mỗi dòng profiles.csv lấy trung vị từng cột, kèm cực trị cho các đại lượng chính. p95 là phần tử thứ ceil(0,95 × số người nhận xác nhận thành công) trong dãy tăng dần. Không thay p95 bằng thời gian trung bình. Không coi p95 của nhóm thành công là tốc độ của cả lớp khi còn thiếu nhiều dòng. Thời gian dưới đây tính từ mốc bấm chung.

| Cấu hình | Số dòng đã ghi thấp nhất đến cao nhất | Trung vị p95 đến biên nhận |
|---|---|---|
| 100 người, PRESS, 1 node single | 100 | 343 ms |
| 100 người, PRESS, 1 node group | 100 | 350 ms |
| 100 lớp, PRESS, 1 node single | 6.862–8.600 | 8,21 giây, chỉ nhóm thành công |
| 100 lớp, PRESS, 1 node queue | 8.721–9.845 | 9,05 giây, chỉ nhóm thành công |
| 100 lớp, PRESS, 1 node group | 10.000 | 5,64 giây |
| 100 lớp, PRESS, 4 node single | 9.810–10.000 | 6,07 giây, có lần thiếu người |
| 100 lớp, PRESS, 4 node queue | 10.000 | 5,78 giây |
| 100 lớp, PRESS, 4 node group | 10.000 | 3,33 giây |
| 100 lớp, READY, 4 node group | 10.000 | 0,65 giây |
| 100 lớp, ROOM, 4 node group sau khi rút ngắn khóa | 10.000 | 3,44 giây tới biên nhận, 11,14 giây tới đủ hai tín hiệu |

Trong ba lượt ROOM đầu, phép kiểm chữ ký diễn ra bên trong khóa Book. Ba lượt 4–6 chỉ giữ khóa để đọc ngữ cảnh rồi kiểm lại cùng phiên, quyền, nonce, khóa và hạn trước khi ghi. Có 30.000 yêu cầu HTTPS trên mỗi lượt lớn và 100 trạm UDP mô phỏng. Trung vị p95 tới đủ hai tín hiệu giảm từ 16,03 còn 11,14 giây. Vì nonce được cấp sau khi có phản hồi, không so thời gian từ mốc bấm với hạn của riêng nonce. Ở lớp 100 người, mức tương ứng là 0,954 và 0,671 giây. Thử riêng sáu lần đồng thời nộp cùng proof trong campus/NetworkTest.java.

Các cột thời gian có đuôi us tính bằng micro giây. Dữ liệu CSV nén GZip theo từng lượt gồm mã lớp, mã sinh viên giả, mốc kích hoạt, ticket, lần gửi đầu và cuối, kết quả, số lần gửi, phản hồi và giờ đọc lại trong H2. Chương trình tắt server và mở lại H2 để kiểm dữ liệu. Trong ROOM, tệp .room.csv.gz ghi thêm kết quả trạm theo cùng lớp và người. Không lưu mật khẩu, khóa, token hoặc dữ liệu sinh viên thật. Kết quả chạy lại ghi tại build/run/scale.

- first_start_us và last_start_us cho biết gói đầu tiên của từng tài khoản thật sự rời bộ phát lúc nào. Hiệu hai mốc là elapsed_first_span_us. Với READY bốn node group, trung vị khoảng phát là 651 ms. Với PRESS cùng cấu hình, trung vị 3,36 giây. Bộ thử đồng bộ lệnh bắt đầu chứ không thể đảm bảo mọi gói rời máy ở cùng nano giây.
- ack_first, ack_any, confirmed và rows phân biệt thành công lần đầu, thành công qua UDP, có cả /me và đã lưu sau mở lại. missing là người chưa có biên nhận, không có nghĩa bị đánh vắng. NEEDS_REVIEW giữ nguyên trạng thái chưa đủ chứng cứ.
- udp_tx bao gồm gửi lại. outside_listener đếm số gói đã gửi mà luồng nhận chưa đọc tới khi dừng. Không thể quy toàn bộ chênh lệch cho mạng. q_drop đếm gói bị từ chối khi hàng đợi đầy. unprocessed_at_stop có thể gồm bản lặp còn xếp hàng khi dừng sau khi client cuối đã trả về. Không lấy số gói bị bỏ làm số người mất lượt.
- pass_7s3 = 1 khi mọi người có dòng và ít nhất 95% nhận biên nhận trong 7,3 giây. Đây là mục tiêu nhóm đặt trước. 47/60 lượt đạt mục tiêu này. Chỉ kiểm đến biên nhận, không bao gồm phòng. pair_by_7s3 đếm riêng người đã nhận đủ hai tín hiệu trong cùng hạn. Trong 60 lượt không có dòng trùng, ghi sai lớp, sai giờ hoặc báo thành công giả theo các điều kiện kiểm trong chương trình. Trình kiểm thử chưa chứng minh độ bền khi hỏng ổ hoặc mất nguồn.
- READY và PRESS trước lúc thêm nhánh ROOM được chạy lần lượt theo các tệp scale-run.diff và scale-group.diff. ROOM trước khi rút ngắn khóa dùng room-before.diff. ROOM sau khi rút ngắn khóa dùng room-after.diff. Các tệp diff biểu thị chênh lệch từ bản bàn giao tới ảnh chụp khi đo. Không áp dụng những thay đổi này lên thư mục làm việc. Kết quả có thể dao động do JVM, lịch CPU, đĩa và tải nền. Số liệu không dùng để so với hạ tầng của HUTECH.

## Vị trí nghẽn đã quan sát

Đợt chẩn đoán chạy riêng từng trường hợp. Với thiết kế quét toàn bộ ticket trong từng lần dọn, READY ghi 1.631/10.000. Phiên lấy mẫu JFR riêng có 265/392 mẫu thực thi trong Book.udp đi qua Book.prune. Xem [phân loại mẫu](evidence/jfr-summary.csv) và [cấu hình](evidence/instrumentation.txt). Không đổi tỷ lệ mẫu thành phần trăm thời gian chắc chắn. Bản có chỉ mục theo buổi và sinh viên, dọn tối đa mỗi giây một lần, vẫn kiểm hạn ở từng lần dùng, ghi 5.508 ở lượt chẩn đoán kế. Tách khâu nhận, gom giao dịch và chia theo lớp giải quyết các vị trí chờ khác nhau. Bảng 60 lượt dùng kết quả sau khi thay đổi chỉ mục. Các tệp chẩn đoán không tham gia tính trung vị.

## Hai lệnh không phụ thuộc nhau

Đọc [thử riêng ROOM và OVERLAP](../overlap/README.md) để thấy điều gì xảy ra khi lấy tín hiệu phòng sớm. Chạy OVERLAP bằng cách thay tên nhánh trong lệnh ROOM. Các tệp ở overlap/evidence lưu riêng 12 lượt, dùng bản trước khi sửa cách hiển thị danh sách đã duyệt. [Chênh lệch mã](../journey/evidence/pre-roster.diff) nằm ở thao tác tra lịch và danh sách. Các tác vụ gửi gói giữ nguyên. Có thêm mốc giao và mốc bắt đầu tác vụ. Không trộn hai bộ số đo.
