# Khi giảng viên không nhận được phản hồi của lệnh lưu

Chạy từ PowerShell ở thư mục gốc với JDK 21 trở lên. Hai lần đợi là có chủ đích, mỗi lần vượt ngưỡng đọc 8 giây của Client. Kết quả lần chạy mới ở build/run/readback/checks.txt.

~~~powershell
.\readback\Run-Readback.ps1
~~~

## Sự cố buộc nhóm kiểm lại giả định

Trong [lần chạy từ gói ban đầu](evidence/observed-timeout.txt), phép thử Capacity với danh sách 150 tới sau vòng 1 rồi dừng. Phía giảng viên chờ câu trả lời POST /review quá 8 giây, sau đó Host báo quá hạn đóng. Đây là lượt duyệt bằng HTTPS sau khi đã nhận các lượt sinh viên. Không tính phần chưa hoàn tất là một phép đo đạt. Sáu lần chạy lại độc lập, [1](evidence/capacity-1.txt), [2](evidence/capacity-2.txt), [3](evidence/capacity-3.txt), [4](evidence/capacity-4.txt), [5](evidence/capacity-5.txt), [6](evidence/capacity-6.txt), mỗi lần đều hoàn thành 10 kiểm tra giới hạn và 13 lượt với cùng mã đã biên dịch. Chưa tái hiện được nguyên nhân của lần lỗi. Thử có điều khiển bên dưới kiểm tra cách xử lý hậu quả. Không tăng thời gian chờ và không tự động phát lại lệnh sửa sổ.

## Hai tình huống nhìn giống nhau ở client

[ReadbackTest](ReadbackTest.java) dùng HTTPS và cơ sở dữ liệu cục bộ. Một CountDownLatch trong lớp thử chặn một yêu cầu, có hạn tự thoát, không giữ khóa sổ. Cả hai tình huống đều để Client phát sinh SocketTimeoutException thật. Đồng hồ nghiệp vụ của Check.Lab là đồng hồ thử.

- **Sau COMMIT.** Server đã ghi MANUAL, phản hồi chưa ra khỏi lớp thử. Một GET thấy dữ liệu thay đổi. Cố gửi lại với version cũ bị từ chối 409. Nhật ký chỉ có một quyết định.
- **Trước giao dịch.** Lệnh MANUAL còn chờ. GET thấy phiên bản cũ và chưa có quyết định. Một thao tác khác của giảng viên trong tình huống thử ghi ABSENT sau đối chiếu. Khi nhả lệnh đang đợi, nó đã cũ nên bị từ chối 409. Đây là kết quả kiểm soát cạnh tranh, không phải quy tắc tự ghi vắng.
- **Không đọc được sổ.** Sau khi Host đóng, đọc lại cho UNKNOWN. Lỗi 403 khi đổi tài khoản phải tới được người gọi.

[Readback](Readback.java) là hàm gợi ý cho client giảng viên, chạy riêng. Nó chỉ gọi GET sổ một lần. SAME_VERSION nghĩa là thời điểm đọc chưa thấy thay đổi. CHANGED chỉ báo có thay đổi, có thể do người khác. Người dùng cần kiểm nội dung và nhật ký trước khi quyết định. Không có request ID cho từng thao tác giảng viên, nên không thể quy tất cả thay đổi cho lệnh vừa gửi. Không ghi lại phiên bản bất kỳ vào POST một cách tự động.

[Bước kiểm thử đầu tiên](evidence/first-run.txt) cho thấy luôn trả UNKNOWN bỏ sót thay đổi đã lưu. Sau khi thêm bước đọc có phân quyền, [23 điều kiện](evidence/checks.txt) đều đạt. Bộ kiểm này chạy độc lập với Campus, Journey và các phép đo p95. Không thay đổi logic ghi của Book, code cấp quyền hay ứng dụng Android.
