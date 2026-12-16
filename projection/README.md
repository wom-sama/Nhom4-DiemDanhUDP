# Từ ảnh QR đến chuỗi dùng cho /admit

Bộ thử này chỉ kiểm ảnh thuần đen trắng do QRCodeWriter tạo ở 384 × 384 pixel. Nó không đo camera, độ rung, góc chụp hoặc khả năng đọc mã trên máy chiếu.

~~~powershell
.\projection\Run-Projection.ps1
~~~

NetworkTest từng dừng ngay trước kiểm tra 20 do ZXing báo [không tìm thấy QR](evidence/network-before.txt) trên ảnh trong bộ nhớ. Bộ [ProjectionTest](ProjectionTest.java) tạo 4.096 dữ liệu thử tái lập được với năm mã buổi khác nhau và nội dung công khai có dạng LTM4|sid|Base64url. Chỉ bộ thử dùng seed cố định. Server vẫn dùng SecureRandom cho từng mã thật của bộ lab.

- [Trước sửa](evidence/before.txt) có 16 lỗi trên 4.096 mẫu, gồm 6 NotFoundException, 7 ChecksumException và 3 FormatException. LTM10 tái hiện được lỗi không tìm thấy ở mẫu có chỉ số 1026. Đó là ví dụ cùng loại lỗi, không khẳng định có cùng nội dung với ảnh ngẫu nhiên đã mất.
- [Thay đổi](evidence/decoder.diff) có phạm vi là lớp Projection. Ảnh từ QRCodeWriter có đúng một QR, đen trắng, vuông, thẳng và đủ lề. Dùng [DecodeHintType.PURE_BARCODE trong ZXing 3.5.4](https://zxing.github.io/zxing/apidocs/com/google/zxing/DecodeHintType.html#PURE_BARCODE) để đọc trực tiếp lưới mã trong điều kiện này. Xem [QRCodeReader.decode](https://github.com/zxing/zxing/blob/zxing-3.5.4/core/src/main/java/com/google/zxing/qrcode/QRCodeReader.java). Vẫn giải mã từng điểm ảnh, không trả thẳng chuỗi đầu vào.
- [Sau sửa](evidence/after.txt) đọc đúng 4.096 trên 4.096 ảnh tương ứng. Kết quả mới ghi vào build/run/projection/checks.txt. Thử riêng network của Campus xác nhận dữ liệu đọc được thật sự được gửi qua HTTPS để nhận check-in ticket rồi phát gói UDP. Bước đọc ảnh không thay bước kiểm buổi, danh sách, hạn hoặc quyền trên server.
- Với khung hình thật có nền, góc nghiêng hoặc nhiều vật thể, cần quy trình nhận dạng và kiểm thử camera riêng. Không áp dụng chế độ ảnh thuần cho mọi khung hình. Khi ảnh không đọc được, giao diện có mã tay bốn chữ số do server cấp và giới hạn số lần nhập. Mã tay nằm ngoài ảnh QR.

Bài thử độc lập với 292 kiểm tra Campus và không sửa dữ liệu các lượt đo tải gốc.
