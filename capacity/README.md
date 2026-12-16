# Sĩ số và tải đồng thời

Trong [ảnh HUTECH ERP](https://file1.hutech.edu.vn/file/editor/qlcntt/124871-04gv-gv-diem-danh.jpg), danh sách có 107 người. Đây là lý do kiểm tra ngưỡng 100 sinh viên của Book. Ảnh không cho biết số thiết bị đồng thời hay tốc độ xử lý của HUTECH.

~~~powershell
.\capacity\Run-Capacity.ps1
~~~

Chạy từ thư mục gốc bằng JDK 21 trở lên. [Capacity.java](Capacity.java) dùng Host, Auth, Book, Client, H2 mã hóa và hai cổng cục bộ. Không kết nối dịch vụ ngoài. Đọc kết quả sau dòng PASS. Lần chạy mới ghi vào build/run/capacity và dùng các tệp tạm riêng. Bộ dữ liệu bên dưới được giữ nguyên.

## Giới hạn mở lớp

[10 kết quả HTTP](evidence/limits.csv) tách điều kiện nghiệp vụ khỏi khả năng nhận UDP. Mở phiên đúng trả 201, vượt ngưỡng trả 400. Chỉ mã Java khởi tạo Book mới có thể chọn mức 100 hoặc 150. Không có trường nâng giới hạn trong URL hoặc form.

| Cấu hình | 100 | 101 | 107 | 150 | 151 |
|---|---|---|---|---|---|
| Mặc định | 201 | 400 | 400 | 400 | 400 |
| Thử nghiệm | 201 | 201 | 201 | 201 | 400 |

## Một máy, nhiều luồng

Mỗi cỡ lớp có một vòng làm nóng và ba vòng đo. Các client đã đăng nhập và có check-in ticket riêng trước CyclicBarrier. Tính từ trước khi gọi Client.send đến khi nhận kết quả, gồm tạo packet và socket, chờ, xác minh và đường khôi phục nếu có. Khoảng này khác phép đo ở trang 9 và 24. Chỉ thử vòng lặp cục bộ ở mức 150. Xem [13 vòng](evidence/batches.csv) và [từng lượt](evidence/times.csv), cột duration_us tính bằng micro giây.

| Sĩ số | Số lượt của ba vòng | p95 từng vòng quy đổi sang ms | Kết quả SAMPLE mỗi vòng |
|---|---:|---|---|
| 101 | 303 | 78,195 / 106,974 / 40,182 | 20 xác minh, 81 chưa kiểm |
| 107 | 321 | 24,332 / 27,034 / 22,999 | 21 xác minh, 86 chưa kiểm |
| 150 | 450 | 44,659 / 34,430 / 41,411 | 30 xác minh, 120 chưa kiểm |

Lọc scenario=all, round>0. Có 1.074 yêu cầu đầu, 1.074 lần gửi và 1.074 dòng H2. Mỗi nhóm chỉ có ba vòng đo theo thứ tự tăng sĩ số. Ảnh hưởng JIT, cache và tải nền chưa tách được. Không suy ra lớp đông xử lý nhanh hơn, cũng không suy ra năng lực tiếp nhận 150 lượt đăng nhập cùng lúc.

## Một người không thể gửi

F107R1 dành riêng cho tình huống 107 người đều có mặt và SV107 không gửi gì. Đây là cách bỏ một client có chủ đích. Hành vi chặn gói tin và thử lại được kiểm riêng trong [bài thử mạng](../docs/Do-luong.md).

1. Có 106 biên nhận và đếm 107 người. Dù đã lấy mẫu 21, server bắt buộc FULL.
2. Sau 106 quyết định VERIFIED, gửi chốt sớm trả 409. Giảng viên kiểm người cuối và ra quyết định MANUAL. [CSV](evidence/F107R1.csv) có 107 dòng, giờ SV107 trống.
3. GET /audit cho 100 sự kiện cuối trong [TSV](evidence/F107R1-audit.tsv). Không thấy OPEN ở trang đó. [Thử nghiệm tiếp theo](../review/README.md) lấy được cả phần cũ bằng /audit-page trên một phiên khác có cùng sĩ số.
4. FULL tăng thêm 86 lần đối chiếu so với mẫu dự kiến. Với giả định 5 giây mỗi người, phát sinh 430 giây. Đây là ước lượng để ra quyết định, chưa quan sát giờ thao tác tại lớp. Việc chuẩn bị và trả lời trong bộ thử đều được mô phỏng.

