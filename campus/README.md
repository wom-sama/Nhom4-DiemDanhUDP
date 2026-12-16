# Xác thực, đối chiếu ngoại lệ và quản lý lớp

Chạy từ thư mục dự án bằng PowerShell. Chỉ dùng dữ liệu giả, JDK 21 trở lên, H2 và ZXing kèm gói. Script kiểm SHA-256, biên dịch bằng --release 21, giới hạn heap ở 192 MiB và ghi kết quả mới vào build/run/campus. Các tệp evidence giữ đúng lượt được trích trong báo cáo. Mẫu chọn ngẫu nhiên có thể khác khi chạy lại.

~~~powershell
.\campus\Run-Campus.ps1 all
~~~

Có thể thay all bằng policy, api, network, cohort hoặc tap để chạy từng phần. Lần trích dẫn gồm [22 điều kiện chính sách](evidence/policy.txt), [46 kiểm tra API và đổi khóa](evidence/api.txt), [39 kiểm tra qua mạng](evidence/network.txt), [168 tổ hợp lớp và tình huống](evidence/cohorts.csv) và [17 kiểm tra thẻ trong 8 kịch bản](evidence/tap.txt). Tổng 292. Một phép thử có thể đạt vì đã tái hiện đúng một trường hợp nhận sai. Xem cột wrong_positive và unresolved trước khi kết luận.

## Ý nghĩa từng cơ chế

- Auth giữ hồ sơ ủy quyền theo tài khoản, lớp và khóa công khai. Nhánh mật khẩu dùng PBKDF2 và ECDSA. Nhánh Federation dùng chữ ký của bộ cấp danh tính mô phỏng và thiết bị. Hai chữ ký tách ngữ cảnh, cùng ràng buộc chủ thể, máy, mục đích LOGIN hoặc MOVE, nonce, hạn và dịch vụ nhận. Server chỉ nhận thuộc tính đã định, cấp vai trò từ danh mục cục bộ. Bản thử này chưa thực hiện OpenID Connect hay tài khoản trường.
- MOVE yêu cầu phê duyệt ngoài thiết bị của bộ phát hành thử. Server khóa sổ, loại bỏ khóa đã gắn với tài khoản khác, hủy phiên và dữ liệu xác nhận cũ, đặt lại tín hiệu phòng chưa chốt và yêu cầu xác nhận lại khi cần. Phiên bản sổ đã chốt và thời điểm ghi gốc được giữ. Thử thay máy khi đã cấp mã riêng trong CampusTest.replacementDuringReview. Danh bạ, khóa và phiên trong bộ nhớ phải được cấp lại từ nguồn tin cậy khi khởi động mới.
- Campus nhận giờ học, quyền dạy, danh sách các học kỳ và thay đổi được cấp sẵn. Không nối ERP. Chỉ một lớp học phần trên mỗi tài khoản thử, có nhiều buổi và hai kỳ. Khi bổ sung, trình duyệt gửi digest của phần chênh lệch đã xem. Server tính lại, kiểm phiên bản và quyền. Chưa tự xóa người hoặc thay đổi danh sách sau khi ngừng nhận.
- Admission phát QR chứa LTM4|sid|chuỗi_ngẫu_nhiên_128_bit và mã dự phòng bốn chữ số riêng. Đổi theo cửa sổ 30 giây tính từ lúc mở. Cả hai hết hiệu lực khi buổi đóng. Sai mã nhập tay 3 lần trên một tài khoản hoặc 15 lần toàn buổi trong 60 giây thì từ chối 429. Nhánh QR còn dùng được. Giới hạn gộp có thể ảnh hưởng cả lớp. Projection kiểm ảnh QR tạo trong bộ nhớ bằng ZXing, chưa thử camera hay trình chiếu thật.
- Sau khi cấp check-in ticket, Java dùng UDP. Client chỉ có HTTPS có thể gửi cùng frame đã mã hóa dưới dạng Base64url qua /deliver và nhận ACK cùng quy tắc. Server kiểm cả bearer, sid và chủ ticket. Không đưa mã đăng nhập, mật khẩu, khóa UDP hoặc danh sách vào QR. API sử dụng cùng MIME form và TLS 1.3 như bản cơ sở. Bản Java chưa có GUI.

## Endpoint mở rộng

Mọi đường dẫn dưới đây đều bắt đầu bằng /v2. Dấu {sid} chỉ nơi thay mã buổi. Ngoại trừ lúc đăng nhập, phải có Authorization với Bearer access token. Chỉ bật các đường này khi dựng Campus như trong NetworkTest.Fixture. Bản cơ sở LTM04 vẫn dùng mã sáu số ở /code và /tickets. Cấu hình Campus khóa đường mở lớp tự nhập, cấp mã sáu số và thêm người trực tiếp.

| Yêu cầu | Điều kiện và phản hồi |
|---|---|
| POST /challenge rồi POST /campus/identity | Nhận nonce. Trình xác nhận của bộ cấp danh tính và chữ ký thiết bị. Trả token của phiên mới. |
| GET /campus/home, GET /campus/terms, POST /campus/schedule | Lọc theo chủ thể. EMPTY, OPEN hoặc CHOOSE theo số buổi đang nhận. Chọn term để xem lịch. |
| POST /campus/{sid}/open | Giảng viên đúng lịch, chọn mode. Server điền danh sách, hạn dùng và kiểm sĩ số. |
| GET /campus/{sid}/diff, POST /campus/{sid}/apply | Xem trước rồi gửi digest. Từ chối bản cũ và thao tác xóa, áp dụng phần thêm khi còn OPEN. |
| POST /campus/{sid}/search | Chỉ giảng viên của buổi, tìm theo mã, lớp hoặc tên không dấu trong danh sách. |
| GET /sessions/{sid}/project | Giảng viên nhận sid, qr, code, until để hiển thị. Không lộ dữ liệu cá nhân. |
| POST /sessions/{sid}/admit | Sinh viên gửi một trường qr hoặc code. Trả cùng định dạng ticket như bản cơ sở. |
| POST /sessions/{sid}/deliver | Gửi frame của chính phiên qua HTTPS, trả ack. Không tự tạo lượt khi hết hạn. |
| POST /campus/{sid}/nonce rồi /presence | Chỉ trong ASSISTED khi còn OPEN. Xác nhận chữ ký thiết bị và trạm, thêm đầu đọc nếu lớp yêu cầu. |
| POST /sessions/{sid}/triage | Chủ buổi gửi headcount, trusted và version ở REVIEW. Trả danh sách cần đối chiếu, số dòng có hai tín hiệu và cỡ mẫu. |
| POST /sessions/{sid}/batch | Chọn đích danh từng mã theo direct, manual, absent, xác nhận sid, lý do và version. Không mặc định có mặt. Chỉ dùng sau khi kiểm. Sai một dòng thì rollback toàn bộ thao tác. |
| GET /sessions/{sid}/summary hoặc /detail | Giảng viên đọc tổng hợp. Sinh viên đọc riêng phương thức, giờ gốc, giờ quyết định và kết quả của mình. |
| POST /campus/history | Chọn term. Sinh viên đọc dòng của mình và tổng số buổi được xác nhận vắng. Giảng viên đọc số liệu các buổi đã chốt thuộc quyền. |

## Trạm phòng, thẻ và giới hạn của tín hiệu

1. Server tạo nonce 32 byte, giữ ánh xạ theo buổi, thiết bị thông qua token, người và hạn tối đa 15 giây. Challenge mới thay challenge cũ. Có thể làm bước này dù mất gói CHECKIN.
2. Máy sinh viên ký tên phòng và nonce. Gửi qua UDP nội bộ 64 byte gồm nonce và SHA-256 của chữ ký. Trạm ký dữ liệu vừa nhận kèm định danh phòng, trả 64 byte ECDSA P-256 dạng P1363. Kênh này không truyền tên hoặc access token. Chữ ký bảo đảm nguồn và toàn vẹn, không làm dữ liệu biến mất trên đường truyền.
3. Client chuyển hai chữ ký qua HTTPS. Server lấy public key từ đăng ký sẵn và khóa trạm trong lịch. Kiểm chữ ký bên ngoài khóa sổ rồi kiểm lại đúng challenge chưa dùng, hạn, phiên, thiết bị và trạng thái OPEN trước khi ghi. Một trong sáu yêu cầu trùng đồng thời được ghi. Nếu gói trạm mất, tín hiệu vẫn thiếu. Có thể xác nhận lại khi còn mở hoặc xin đối chiếu.
4. Ở buổi yêu cầu thẻ, CardDesk mô phỏng đầu đọc xác thực chữ ký bằng khóa **khác** trên thẻ rồi ký xác nhận cho định danh trong danh mục, buổi, trạm, nonce và phản hồi. Việc bật chế độ là cấu hình tin cậy trong bộ thử. Không đọc NFC thật. Cần cấp khóa, trạm tin cậy, giới hạn phạm vi mạng và bảo vệ khóa trạm mới có thể triển khai. Địa chỉ IP không xác định vị trí vật lý. Trạm giả lập chỉ bind loopback.
5. Với ASSISTED, ghép biên nhận và tín hiệu phòng theo từng mã sinh viên. Đưa mọi dòng thiếu một hoặc cả hai tín hiệu, phản ánh và tối đa ba người rút đều không lặp trong nhóm đủ điều kiện vào diện kiểm. Số ba là tham số thí nghiệm, chưa có cơ sở xem là mức bảo đảm. Dòng đủ điều kiện còn lại mang nhãn SUPPORTED. Không gắn VERIFIED. Thiếu trạm, trạm không đáng tin, số khớp vượt số người đếm, phát hiện dòng có đủ hai tín hiệu nhưng người vắng hoặc đếm lại sẽ yêu cầu FULL. Khi bất nhất chưa giải thích, /finalize từ chối. Giảng viên phải đối chiếu tiếp hoặc đếm lại. FULL đã bật không thể hạ.
6. Ảnh chụp QR không tự tạo tín hiệu phòng. Khi có chuyển tiếp trực tiếp hoặc cho mượn thiết bị và một khách bù vào sĩ số, hai tín hiệu có thể cùng sai. Thẻ độc lập giúp khi người cầm điện thoại thiếu thẻ tương ứng, nhưng cả máy và thẻ đều có thể bị cho mượn. Với mục đích bắt buộc xác nhận từng người, dùng FULL và quy trình kiểm danh tính phù hợp.

## Đọc kết quả

- CohortTest tạo sự thật mô phỏng trước khi chọn mẫu, dùng 4 cỡ lớp × 14 tình huống × 3 chính sách. Lệnh điều khiển gọi hàm xử lý trực tiếp, UDP sử dụng socket thật. Bộ network kiểm API HTTPS riêng. Xem [dữ liệu chi tiết nén GZip](evidence/ground-truth.csv.gz) để kiểm từng sinh viên. Thời gian dùng đồng hồ giả lập, không tính tốc độ con người. checked đếm số người riêng biệt đã được bộ thử gán thao tác xem thẻ, không đếm mọi lần gặp hay mọi lần bấm. review_calls đếm lệnh ghi kết luận. Khi cần đếm lại, lệnh đếm lại tính riêng ngoài cột này.
- LAB105 có SV106 ở lớp thiếu biên nhận và SV107 vắng có biên nhận. Trong lần lưu, ba người chọn ngẫu nhiên là SV1, SV34 và SV49. Có 5 người được kiểm và 102 dòng SUPPORTED. C107X của bộ recovery cũ dùng cặp mã đảo ngược. Không nối hai ca theo mã người.
- [Kết quả thẻ](evidence/tap.csv) cho 8 tình huống riêng, 107 người. TAP4 và TAP5 phát hiện chênh lệch, phải kiểm đủ 107. TAP6 có người cho mượn cả hai vật và người ngoài bù vào số đếm. Mẫu không chứa người đó nên còn một dòng nhận sai. Mỗi kết luận chỉ thuộc lượt minh họa. Thứ tự và số người lọt có thể khác khi chạy lại.
- Không suy từ số dòng kiểm sang phần trăm tiết kiệm thời gian. Người học, trạm, thẻ và xác minh ngoại lệ đều tốn công. Hệ thống chưa thử ở lớp thật hay so thời gian với HUTECH. Các lệnh xoay khóa và dữ liệu danh bạ không phải dịch vụ quản trị dùng được trong sản phẩm.
