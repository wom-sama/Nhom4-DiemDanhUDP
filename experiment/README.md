# So sánh hai đường gửi trên máy cục bộ

Trang 11 của bài Nhóm 4 hiện tại so p95 từ lúc có check-in ticket tới khi xác minh xong ACK. Số liệu ở cột delivery_p95_us. Với 100 client, ba lần đo lần lượt là 60,366 / 116,124 / 125,772 ms cho UDP và 50,622 / 72,594 / 56,405 ms cho HTTPS đã có kết nối. UDP cần mở socket mới. Bảng dưới trình bày thêm toàn bộ thời gian tính từ trước khi xin ticket. Hai phép đo dùng cùng mẫu và trả lời hai câu hỏi khác nhau. Bộ thử Java này nằm ngoài chương trình demo. Server của phép đo gốc là một cấu hình riêng. Bản mở rộng campus hiện có /deliver nhưng không dùng số đo này cho endpoint đó.

## Chạy lại

Từ thư mục có Run.ps1, dùng PowerShell và JDK 21 trở lên.

~~~powershell
.\experiment\Run-Compare.ps1
~~~

Lệnh tự biên dịch, xác minh H2 qua SHA-256, dùng heap tối đa 192 MiB rồi đóng hai dịch vụ. Hai tệp mới nằm trong build/run/compare. Chỉ đọc chúng sau khi thấy dòng PASS comparison và lệnh kết thúc thành công. Ba đợt đã dùng trong bài thuyết trình nằm ở [data](data). Không cộng lần chạy mới vào các mẫu đã công bố.

## Hai luồng

1. Mỗi tài khoản thử đăng nhập bằng Java Client. Mỗi người có khóa riêng. Giảng viên tạo một buổi mới cho mỗi vòng. Các luồng chờ nhau ở CyclicBarrier.
2. Bắt đầu đo trước POST /tickets. Tất cả client dùng HTTPS của Host. Sau khi nhận ticket, client tạo gói 62 byte theo packet format v2.
3. Nhánh UDP tạo DatagramSocket, gửi một gói đến Host.listen và nhận ACK. Nhánh HTTPS đặt gói cùng định dạng vào body của HTTP/1.1 POST tới dịch vụ Control. Đây là dịch vụ tạm có cổng riêng trên 127.0.0.1, chỉ có trong thí nghiệm. Hai hướng cùng xử lý bằng Book.udp, cùng H2 và cùng kiểm tra AES-GCM. Mỗi yêu cầu dùng ticket, IV và request ID riêng.
4. Control tạo chứng thư dùng trong một lần chạy. Mỗi client tin đúng chứng thư đã cấp, kiểm địa chỉ máy chủ và dùng TLS 1.3. Trước mỗi vòng, cả hai nhóm mở sẵn kênh đối chứng bằng POST rỗng. Trong nhóm HTTPS, bộ thử kiểm cổng nguồn TCP do server thấy ở lần đo trùng với lần làm nóng. Nếu cổng thay đổi, phép đo bị loại bằng lỗi và phải điều tra.
5. Dừng đồng hồ sau khi giải mã và kiểm ACK 71 byte của đúng lượt có status RECORDED. Sau khi toàn bộ client hoàn tất, giảng viên đọc tổng, đóng nhận và từng client đọc GET /me. Số biên nhận phải bằng cỡ lớp. Giờ của mọi ACK phải bằng giờ tra cứu. Bất kỳ sai lệch nào làm hỏng cả phép thử. Không thử lại trong lần đo này.

## Mẫu và giới hạn

Mỗi lần chạy JVM có 20 buổi. Với từng cỡ lớp, vòng 0 lần lượt chạy UDP và HTTPS để làm nóng. Bốn vòng sau lần lượt chạy HTTPS trước, UDP trước, HTTPS trước và UDP trước. Hai nhánh cùng danh sách và kích thước, thực hiện kế tiếp trên các mã buổi khác nhau. Đây là nhiều client trên một máy. Máy tính cũng chạy cả hai dịch vụ.

| Client | Mẫu mỗi hướng trong một lần chạy | p95 UDP, ms theo lần 1 / 2 / 3 | p95 HTTPS, ms theo lần 1 / 2 / 3 |
|---:|---:|---|---|
| 40 | 160 | 73,323 / 77,276 / 115,707 | 101,456 / 114,307 / 130,040 |
| 100 | 400 | 110,656 / 157,317 / 170,582 | 127,928 / 158,988 / 159,069 |

Ba lần chạy có tổng cộng 4.200 lượt, trong đó 840 lượt khởi động bị loại khi tính thời gian, còn 3.360 lượt. Không gộp với 500 lượt đầu trong từng đợt đo riêng UDP trong evidence/. Các lệnh load và hundred lấy ticket trước khi bắt đầu đo.

**Giải thích sự đổi thứ tự.** Ở 100 client, p95 của UDP thấp hơn trong hai lần đầu. Lần thứ ba, HTTPS thấp hơn. So sánh này phản ánh hai cách triển khai trong phòng thử. Các luồng có thể chờ nhau trong Book. Số worker, socket, lịch chạy JVM và I/O khác nhau. Thời gian cấp ticket cũng thay đổi khi các lượt điểm danh trước đã bắt đầu ghi. Dữ liệu chưa cô lập riêng tác động của từng yếu tố.

Bài thử giữ cả ticket và AES-GCM để so cùng phép xử lý. Một phương án HTTPS tối ưu có thể ghi trong một POST duy nhất. Ở đây chưa đo phương án đó. Cần đo trên Wi-Fi thật, nhiều điện thoại, theo dõi mất gói, thời gian đăng nhập, lỗi và thời gian giảng viên xử lý. Không suy diễn tốc độ hoặc khả năng chống gian lận của hệ thống khác.

## Tự kiểm số liệu

- [Lần 1](data/run-1/summary.csv), [lần 2](data/run-2/summary.csv), [lần 3](data/run-3/summary.csv). Mỗi thư mục chứa cả readings.csv với từng quan sát. Các dấu phẩy trong CSV dùng để phân cột. Các cột kết thúc bằng _us là số nguyên micro giây.
- Lọc cùng clients, path và round lớn hơn 0. Sắp delivery_us khi kiểm slide 11, hoặc total_us khi kiểm bảng trên, theo thứ tự từ nhỏ đến lớn. Lấy giá trị thứ 152 trong 160 hoặc 380 trong 400 theo thứ tự đánh số từ 1, rồi chia 1.000 để có ms. Đây là phép lấy phân vị theo thứ hạng, có thể khác cách nội suy mặc định của bảng tính.
- ticket_us tính từ lúc bắt đầu gọi API đến khi đã nhận ticket. delivery_us tính từ sau đó đến lúc xác thực được ACK, gồm cả việc tạo gói và xử lý socket. total_us lấy trực tiếp từ hai đầu mốc của cùng client. Làm tròn xuống ở từng phép đổi nano giây sang micro giây có thể tạo sai khác 1 µs. Không cộng p95 của từng giai đoạn.
- reused_tls bằng 1 khi nhánh HTTPS dùng lại kênh đã mở, bằng -1 cho nhánh UDP vì chỉ số này không áp dụng. db_rows là số biên nhận chung của buổi, lặp trên tất cả dòng. Không tính tổng cột này. ack_epoch_ms và lookup_epoch_ms là hai mốc cần bằng nhau cho từng người.
- Mã thực hiện có trong [Compare](Compare.java), [Control](Control.java), [CompareCheck](CompareCheck.java) và [bộ thử tải chính](../test/ltm/Load.java). Mỗi lần chạy đã kiểm riêng các điều kiện của phép đối chứng. Những kiểm tra đó không cộng vào 104 kiểm tra của chương trình cơ sở.

