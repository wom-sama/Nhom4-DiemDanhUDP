# Kiểm lại số liệu

Các tệp Python chỉ đọc chứng cứ cục bộ, dùng thư viện chuẩn và ghi kết quả tính lại vào build/run/audit. Chạy verify.py bằng Python 3.10 trở lên, không bật chế độ bỏ các câu lệnh assert. Từ thư mục gốc, dùng python .\classroom\audit\verify.py.

- **Biểu đồ** kiểm 4.200 quan sát gồm cả phần làm nóng. Biểu đồ lấy 100 client, 400 mẫu mỗi kênh, 3 lần sau làm nóng. Không dùng phép trừ hai p95 để suy ra một p95 khác.
- **Tám ca gốc** đọc cohorts.csv và ground-truth.csv.gz, ghép theo buổi và sinh viên. signals.csv.gz thuộc thử trực tiếp. roundtrip-users.csv thuộc hai lần chạy qua socket trên cùng tám lớp.
- **18 lần FAST** kiểm 120.600 lượt đã ghi và p95. timing.py tính độ dài các giai đoạn theo từng người, không thay thế đồng hồ server. **15 lần có độ trễ** kiểm 90.600 lượt. HTTP 403 không được loại khỏi số liệu độ trễ toàn bộ. Bài riêng về lùi thời điểm thử lại có 400 lượt chỉ ở pha xác nhận.

## Khác biệt mã nguồn tại thời điểm đo

Dùng SHA-256 để nhận biết bản mã. Tệp .diff trong thư mục này cho thấy các thay đổi, không cần áp dụng để chạy lại.

- Book.java khi đo FAST lượt 1–3 có mã 801a1b71367edc580ceae9159bff4ec9501e55797a0d54a918ce557ca5f3a3b2. Lượt 4–6 và các lượt thêm 80 ms dùng f2c56fb760aa274785aea61ffb6ecb54ac9cecd3993f83f225e75d75c0518e33. Khác biệt ở duyệt nhóm và phản ánh sau khi ngừng nhận. Xem Book-during-runs.diff.
- Bản giao thêm đúng thông tin hiển thị ở /detail cho CLASS. Xem Book-detail.diff. SHA-256 của Book.java là 3499221b577a99b980705a720d56df7b9ec14d13ea1470017ce29325f660382a. Tất cả kiểm tra thường quy gồm cả term, roundtrip và bài 100 người được chạy lại sau thay đổi này.
- Bản LoadTest.java đo 18 lần đầu có mã 820ca182849d669c20e2cc26ed1ae858bec3a5376a62e99e7a710b928b47fb85. Khi thêm tùy chọn WAIT80, PAIR80 và lưu chi tiết các lượt chưa xác nhận, mã đổi thành 949d0d7d6f2f69a76acb0c968678afc53f326f64abb0005a0cfd6db7ca667e6c. Xem LoadTest-delay.diff.
- Các tệp chạy mới để trong build. Không thay thế kết quả đã công bố để làm đẹp chỉ số. Không coi việc có dữ liệu thử trên loopback là chứng cứ vận hành ở trường.
