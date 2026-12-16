# Đọc nhật ký và giảm tải khi kiểm FULL

Từ thư mục gốc chạy lệnh sau với JDK 21 trở lên.

~~~powershell
.\review\Run-Review.ps1
~~~

Script chạy [24 kiểm tra API](evidence/checks.txt) và [30 lượt FULL](evidence/performance.csv). Đọc dữ liệu mới trong build/run/review khi cả hai lệnh Java đã qua. Tệp gốc vẫn ở evidence. Mỗi JVM giới hạn heap 192 MiB, chỉ làm việc trên loopback. Các ví dụ 107 người dùng cấu hình 150. Tên, thẻ và cách kiểm tra người thật được giả lập.

## Thay đổi và điều kiện giữ an toàn

Mã [ReviewCheck.java](ReviewCheck.java) kiểm việc server trả decision, mode và version mới sau POST /review. Hai client khác nhau chỉ ở số lần đọc bảng. Cùng một backend, cùng quy tắc FULL và một người mất mạng trong mỗi lớp.

- **reload** gọi GET bảng trước mỗi quyết định rồi đọc lại trước khi chốt.
- **reuse** đọc bảng lúc đầu và cuối. Giữa hai lần đọc, lấy version từ lần ghi thành công liền trước. Khi có ai đó gửi phản ánh hoặc sổ thay đổi, yêu cầu cũ bị chặn với 409. Cần tải lại và xem xét, không tự gửi đè. Nếu mất phản hồi, cũng tra lại trước. Kết quả phải xác nhận FULL khi điều kiện chuyển chế độ được kích hoạt.
- Cả hai cách đều có n−1 yêu cầu lấy PIN, n quyết định riêng của giảng viên và một lần chốt. Quy tắc xác minh từng người không đổi. Không có lệnh tự xác nhận cả lớp.
- POST /audit-page dùng form before=0 để bắt đầu. Nếu next khác 0, đưa chính giá trị đó vào before lần kế. Truy vấn theo seq nhỏ hơn mốc và cùng sid. Đọc lại trang 1 nếu cần xem sự kiện mới phát sinh. [Hai trang](evidence/pages.csv) của R107N1K gồm 100 + 11 sự kiện, từ FINAL tới OPEN. Kiểm tra [chuỗi đầy đủ](evidence/R107N1K-audit.tsv) và [sổ đã xuất](evidence/R107N1K.csv). Đây là phiên độc lập với F107R1.

## Cách đo và giới hạn

[CompareReview.java](CompareReview.java) dùng cùng kiểu mạng, cùng logic xử lý trên từng cặp lớp. Từng đợt đã có n−1 biên nhận thật qua UDP. Thứ tự kiểm tra là SV01 đến SV cuối, mỗi người có biên nhận được cấp mã cá nhân riêng. Người cuối có kết luận MANUAL và trống giờ. Mỗi lượt kết thúc phải có n dòng khi xuất, n−1 VERIFIED, một MANUAL, n+4 sự kiện được đọc theo thứ tự giảm dần và không lặp. Theo dõi từng yêu cầu chứ không giả lập thời gian con người.

- Từng cỡ có một cặp làm nóng round=0 rồi bốn cặp chính. reuse chạy trước ở cặp 1 và 4, reload chạy trước ở cặp 2 và 3. Lấy trung vị riêng của bốn giá trị từng nhánh. Mẫu này nhỏ, không dùng để cam kết độ trễ.
- Đo elapsed_us từ lúc giảng viên bắt đầu đọc bảng sau khi đã chọn mẫu đến khi nhận phản hồi chốt. Gồm cấp PIN, các quyết định, GET cuối và POST /finalize. Bỏ qua đăng nhập, điểm danh, đếm sĩ số, chọn mẫu, kiểm thẻ của người thật, xuất tệp và truy vấn nhật ký.
- reply_bytes là tổng độ dài phần thân phản hồi của các lệnh trong khoảng trên. Mã tính lại sau khi dừng đồng hồ bằng đúng hàm Form.encode cho các giá trị trả về. Không gồm request body, header, TLS, TCP, IP hoặc truyền lại ở tầng dưới. Không ghi PIN hay access token ra tệp.
- Các ngưỡng giảm 30% thời gian xử lý ngoại lệ ở lớp là mục tiêu nghiên cứu riêng. Các phép đo ở đây không sử dụng hệ thống HUTECH hoặc người tham gia.

| Người | Request reload → reuse | Trung vị byte phản hồi | Trung vị thời gian chạy, ms |
|---:|---:|---:|---:|
| 40 | 121 → 82 | 161.452 → 10.405 | 233,96 → 213,09 |
| 100 | 301 → 202 | 974.359,5 → 25.922,5 | 550,30 → 495,68 |
| 107 | 322 → 216 | 1.114.039 → 27.753 | 590,52 → 520,10 |

Tại 107 người, số lần GET bảng giảm từ 108 xuống 2, phần thân phản hồi giảm 97,5% theo trung vị. Thời gian máy giảm khoảng 11,9%. Đợt đo này thực hiện trước khi sửa truy vấn theo từng người. [Bài thử bổ sung](../burst/README.md) đo phần truy vấn riêng. Công việc quan sát, kiểm thẻ và giải thích quyết định vẫn là chi phí chính cần đo tại lớp.

