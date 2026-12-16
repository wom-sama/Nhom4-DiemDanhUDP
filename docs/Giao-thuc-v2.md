# Đặc tả API và định dạng gói UDP v2

**API specification** mô tả từng endpoint, phương thức, dữ liệu đầu vào, quyền và phản hồi. **Packet format** quy định thứ tự, kích thước các trường để Java client và server đọc cùng một mảng byte.

- **Access token** nhận sau khi đăng nhập, xác định phiên truy cập HTTPS trong 15 phút. Client đặt token trong header Authorization.
- **Check-in ticket** là thông tin xác thực ngắn hạn do server cấp cho một lần điểm danh. Nó gồm mã buổi học, ticket ID, khóa riêng cho từng chiều và thời hạn. Client dùng ticket cho một yêu cầu UDP và các lần gửi lại của chính yêu cầu đó. Gói UDP không chứa mật khẩu hoặc access token.
- **ACK** là phản hồi có xác thực do server trả qua UDP. ACK chứa mã trạng thái cùng giờ ghi gốc nếu có. **Biên nhận** là bản ghi được lưu trong bảng receipts, có thể tra cứu khi mất ACK.

Đối chiếu Host, Wire, Client, Auth và Book. Dùng thử trong nội bộ máy. Lưu lại hai cổng do hệ điều hành cấp khi khởi tạo Host. Cổng HTTPS và cổng UDP là hai giá trị độc lập.

## Kênh HTTPS và xác thực tài khoản

HTTP/1.1 qua TCP và TLS 1.3. Máy khách chỉ tin chứng thư được truyền riêng bởi bộ thử. Tên đích phải khớp SAN. Không tự động chuyển hướng. Với POST, gửi chính xác `Content-Type: application/x-www-form-urlencoded`, mã hóa phần giá trị bằng UTF-8. Không chèn tham số vào URL. Tối đa 8.192 byte cho request body, 16 trường đơn, không lặp tên. GET không gửi body. Kết quả là biểu mẫu cùng định dạng, trừ tệp CSV. Không ghi token, PIN, mật khẩu hoặc khóa của ticket vào nhật ký.

1. Người quản trị môi trường đã gán tài khoản, lớp, vai trò, khóa công khai EC và mật khẩu. Không có tuyến tự cấp vai trò.
2. POST `/v2/challenge` với user. Máy chủ trả nonce Base64url không đệm. Thời hạn 60 giây. Client ký dãy UTF-8 `LTM2\n<user>\n<nonce>` bằng SHA256withECDSA. Mỗi dấu \n ở đây là một byte LF, không có LF ở cuối. Khóa P-256 trong bản thử. 
3. POST `/v2/login` với user, password, nonce, signature, trong đó signature là chữ ký DER mã hóa Base64url không đệm. Máy chủ kiểm chữ ký và PBKDF2-HMAC-SHA256, salt 16 byte, 600.000 vòng, kết quả 256 bit. Giới hạn 5 lần thử trong 60 giây trước khi đăng nhập thành công. Thành công xóa bộ đếm và thay phiên cũ. 
4. Gắn `Authorization: Bearer <token>` vào lệnh còn lại. Token ngẫu nhiên 32 byte mã hóa Base64url không đệm, sống 15 phút. Đây là token nội bộ, không triển khai OAuth. Đăng xuất bằng POST `/v2/logout` thân rỗng. Nếu mất mạng, không giả định máy chủ đã nhận logout.
5. Ví dụ minh họa cấp check-in ticket sau khi mở lớp. Request body chỉ có mã lớp, danh tính do máy chủ suy ra. Ký hiệu đặt trong dấu góc không phải giá trị thật.

```http
POST /v2/sessions/LTM04/tickets HTTP/1.1
Host: 127.0.0.1:<https-port>
Authorization: Bearer <token>
Content-Type: application/x-www-form-urlencoded
Content-Length: 11

code=482106
```

Kết quả 200 có sid, tid, up, down và expires. Ba trường nhị phân là Base64url không đệm. Mỗi mã lớp sáu chữ số thuộc một khoảng 30 giây tính từ lúc mở. Thời điểm kết thúc mã không vượt quá hạn phiên. Có tối đa năm lần thử mã theo phiên và sinh viên trong 60 giây, kể cả lần hợp lệ. Check-in ticket có hiệu lực tối đa 10 giây và hết hạn ngay khi ngừng nhận. Nếu phản hồi HTTPS bị mất, tra /me trước. Client có thể yêu cầu cấp ticket mới khi ticket cũ hết hạn hoặc sau khi đăng nhập lại. Không dùng ticket của phiên khác.

## Các thao tác HTTPS

Mọi đường dẫn trong bảng dưới nối sau `/v2/sessions/{sid}` trừ hàng đầu. Tên trường phân biệt hoa thường. Mã phiên dài 3–16 ký tự, mở đầu chữ hoa rồi dùng chữ hoa và chữ số. Danh sách sinh viên được gửi thành một chuỗi phân tách bằng dấu phẩy, không có dấu cách. Các trường không liệt kê sẽ bị từ chối.

| Đường dẫn và phương thức | Quyền và dữ liệu vào | Kết quả |
|---|---|---|
| POST /v2/sessions | GV, sid, students, mode, seconds | 201, sid, state, deadline. 1–100 SV cùng lớp theo mặc định, tối đa 150 trong cấu hình thử, 30–7.200 giây, SAMPLE hoặc FULL |
| GET đường dẫn gốc | Chủ phiên | Trạng thái, số lượt, số người, mẫu, kiểu, sĩ số đếm, phiên bản, danh sách và hạn đóng |
| GET /code | Chủ phiên, OPEN | code, until |
| POST /tickets | SV thuộc phiên, OPEN, code | sid, tid, up, down, expires |
| GET /me | SV thuộc phiên, chỉ bản thân | student, sid, at, decision, state, picked, full, reason. at bằng 0 nếu không có biên nhận |
| POST /close | Chủ phiên, OPEN, rỗng | Ngừng nhận sớm, chuyển REVIEW |
| POST /sample | Chủ phiên, REVIEW, size, headcount | Chọn một lần từ người có giờ. Khi chưa có giờ, size bằng 0. Nếu đã có giờ, size từ 1 đến số biên nhận |
| POST /appeal | SV, REVIEW, rỗng | PENDING khi dòng là NO_RECORD hoặc UNCHECKED |
| POST /proof | SV, REVIEW, rỗng | pin, until. Đã ghi sĩ số, có biên nhận, chưa kết luận, có trong mẫu, kiểm toàn lớp hoặc PENDING |
| POST /review | Chủ phiên, REVIEW, student, decision, seen, reason, pin, version | Lưu quyết định và lịch sử trong giao dịch. Trả decision, mode và version mới |
| POST /recount | Chủ phiên, REVIEW, headcount, reason, version | Ghi sĩ số mới, buộc FULL |
| POST /finalize | Chủ phiên, REVIEW, confirm, version | confirm phải trùng sid. Đóng sổ khi đủ điều kiện |
| GET /audit | Chủ phiên | audit gồm tối đa 100 hành động gần nhất, phân tách trường bằng tab |
| POST /audit-page | Chủ phiên, before | audit tối đa 100 hành động, next là mốc của trang tiếp theo hoặc 0 khi hết |
| GET /export | Chủ phiên, FINAL | CSV UTF-8, giữ cả người chưa có biên nhận, giờ UTC+7 |

**Đọc lịch sử**. Với form before=0, server trả trang mới nhất. Nếu next khác 0 thì truyền giá trị đó cho before. Giá trị hợp lệ là 0 hoặc số dương 1–18 chữ số không có số 0 đứng đầu. Đây là cursor, tức mốc đánh dấu vị trí đang đọc. Chọn seq nhỏ hơn mốc của cùng sid, thứ tự giảm dần. Truy vấn thêm một dòng để xác định còn dữ liệu hay không. Không gửi lại before=0 khi next đã bằng 0 trừ khi muốn xem lại từ đầu. POST giữ thống nhất với quy định không truyền tham số qua URL của server này. Thao tác chỉ đọc. GET /audit cũ vẫn trả đúng một trường audit.

**Tải lại sổ**. Client có thể dùng version do lần /review thành công vừa trả về. Sau 409, lỗi chưa biết kết quả hoặc khi cần xác nhận trước /finalize phải tải sổ lại. Đối chiếu thay đổi rồi mới quyết định. Không tự lặp lại thao tác trên một version mới mà chưa kiểm tra. Đọc [phép đo](../review/README.md) để xem phần dữ liệu tiết kiệm được.

**Quy ước lỗi**. 400 sai dữ liệu, 401 chưa xác thực, 403 thiếu quyền hoặc yếu tố xác minh không đúng, 404 không có tài nguyên, 405 sai phương thức, 409 xung đột trạng thái hoặc phiên bản, 413 thân quá lớn, 415 sai loại dữ liệu POST, 429 giới hạn thử, 503 lỗi lưu trữ. Thân lỗi ngắn dạng error=409. Không suy đoán lý do chính xác từ một mã có nhiều nguyên nhân. Đọc lại dữ liệu phù hợp với quyền trước khi gửi lại thao tác thay đổi.

## Packet format của CHECKIN và ACK

Offset được đánh số từ 0, các số nhiều byte dùng big-endian, chưa tính tiêu đề UDP 8 byte hoặc tiêu đề IP. Toàn bộ phần đầu 30 byte là AAD (Additional Authenticated Data), phần được xác thực nhưng không mã hóa. Khóa 32 byte độc lập cho từng chiều. AES-GCM dùng IV 12 byte từ SecureRandom và authentication tag 16 byte để phát hiện sửa đổi. Không tự tái sử dụng IV khi mã hóa lần mới. Gửi lại đúng mảng byte cũ cho cùng yêu cầu.

| Offset | CHECKIN · 62 byte | ACK · 71 byte |
|---|---|---|
| 0 | Phiên bản 2 | Phiên bản 2 |
| 1 | Loại 1 | Loại 2 |
| 2–17 | tid 16 byte | Cùng tid |
| 18–29 | IV ngẫu nhiên | IV mới của máy chủ |
| 30–45 | rid 16 byte đã mã hóa | Cùng rid đã mã hóa |
| 46–54 | Thuộc GCM tag bên dưới | 1 byte status, 8 byte epoch ms đã mã hóa |
| 46–61 hoặc 55–70 | GCM tag của CHECKIN từ 46 | GCM tag của ACK từ 55 |

Giờ lấy từ máy chủ khi bắt đầu xử lý trong Book, trước giao dịch ghi. Máy chủ chỉ phát ACK sau COMMIT. Trạng thái 1 RECORDED và 2 ALREADY_RECORDED luôn kèm giờ gốc dương. Trạng thái 3 CLOSED và 4 TICKET_EXPIRED có giờ bằng 0. Kích thước, phiên bản, loại, ticket ID, GCM tag, phiên đăng nhập hoặc rid sai thì im lặng. Server giữ ticket thêm 15 giây để kiểm tra bản tin lặp hoặc báo hết hạn. Khoảng này không kéo dài hạn ghi. Việc thu hồi access token cũng vô hiệu hóa ticket đang dùng.

**Xử lý mất phản hồi**. Lần đầu gửi ngay. Chờ lần lượt 1, 2 và 4 giây, cộng ngẫu nhiên 0–100 ms mỗi lần. Tối đa ba lần gửi. Tính thời gian chờ bằng nanoTime, không lấy giờ trên máy học viên làm căn cứ. Khi chưa nhận ACK hợp lệ, gọi GET /me. Có giờ thì hiển thị. Chưa có thì xem trạng thái phiên. Mất cả HTTPS thì giữ UNCERTAIN. Hết đăng nhập thì RELOGIN. Lỗi socket có thể khiến client tra sớm hơn. Tổng 7,0–7,3 giây chỉ tính ba cửa sổ chờ danh định, chưa gồm HTTPS.

## Xử lý đối chiếu

| decision | seen | Điều kiện |
|---|---|---|
| VERIFIED | yes | Có giờ, đúng mã cá nhân bốn số trong 45 giây, còn phiên của SV, đã kiểm trực tiếp |
| DIRECT | yes | Có giờ, xác nhận trực tiếp khi không dùng được mã riêng |
| MANUAL | yes | Không có giờ, xác nhận trực tiếp, để trống cột giờ |
| ABSENT | no | Đã kiểm lại và kết luận vắng. Nếu có giờ, buộc FULL |
| PENDING | no | Chờ xác minh. Luôn chặn chốt |

Mọi lựa chọn đều cần reason 1–120 đơn vị UTF-16, bắt đầu bằng chữ hoặc số, không có ký tự điều khiển hay định dạng ẩn. Đếm lại giới hạn lý do ở 100. Gửi pin rỗng với mọi lựa chọn trừ VERIFIED. Không thay đổi trực tiếp trường recorded. Phiên bản lấy từ MAX(seq) trong lịch sử của mã lớp, không phải số dòng biên nhận. Gửi đúng phiên bản với review, recount và finalize, nếu cũ cần đọc lại.

Khi chọn mẫu, số người đếm khác số biên nhận buộc FULL. MANUAL, ABSENT với giờ gốc và recount cũng buộc FULL. Trước FINAL, không còn PENDING. Kiểm mẫu phải xử lý tất cả người được gọi. FULL phải xử lý mọi dòng, số có mặt bằng sĩ số đã đếm. Ngoài mẫu, UNCHECKED và NO_RECORD có thể còn nguyên. Các nhãn này không phải kết luận về sự có mặt.
