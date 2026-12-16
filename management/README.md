# Quản lý sau FINAL trong Java và H2

Đây là phép thử logic quản lý sau khi chốt ở trang 29. [ReviewBook.java](ReviewBook.java) chạy riêng với dữ liệu giả. Không có UI, danh bạ trường, ERP, lịch thật hay endpoint cho người duyệt. Không đưa lớp này ra Internet. Bộ thử đóng vai một dịch vụ đã xác thực người dùng và đã kiểm nguồn dữ liệu. Những tham số actor, course và rows chỉ được truyền trong Java.

~~~powershell
.\management\Run-Management.ps1
~~~

Từ thư mục gốc, dùng JDK 21 trở lên. Script kiểm SHA-256 của H2, giới hạn heap 192 MiB, chạy [ManagementCheck](ManagementCheck.java), ghi dữ liệu mới vào build/run/management và dọn cơ sở tạm. Chỉ dùng kết quả khi thấy cả PASS 117 management và PASS 24 bridge. Đọc [117 kiểm tra](evidence/checks.txt), [lịch sử B06](evidence/B06-audit.tsv) và [các bản đã công bố](evidence/trace.csv) để đối chiếu. Các trường thời gian trong TSV là giờ thực thi, khác với giờ UDP giả định trong trace.csv.

## Một buổi có nhiều đợt nhưng chỉ một kết quả có hiệu lực

- Một học kỳ mẫu có hai lớp S5 và S6. Mỗi buổi có mã lesson riêng. Mỗi đợt đã chốt có sid duy nhất. Khi nhận đợt đầu, capture lưu facts bất biến và công bố phiên bản 1. Đợt sau phải đúng lớp, đúng tập sinh viên. Nó ở trạng thái chờ chọn. Ở bài thử B08 bên dưới, FinalTransfer chuyển dữ liệu giữa hai sổ ngay trong tiến trình.
- Phiên bản mới chỉ trỏ tới một đợt và lưu quyết định khác với đợt gốc trong overrides. Chọn đợt hoặc phục hồi không ghi đè facts. Khi dùng bản cũ, giờ và quyết định đi cùng nguồn được chọn. Bảng so sánh đếm riêng số quyết định đổi, số dòng mới có giờ và số giờ cũ bị thay hoặc không xuất hiện ở nguồn mới.
- Mỗi giao dịch chạy tuần tự trên một kết nối H2 mã hóa. Đề nghị và phê duyệt kiểm lại phiên bản đang công bố. Chỉ lần duyệt đầu hợp lệ có hiệu lực. Ghi kết quả, đổi trạng thái và lưu sự kiện trong cùng giao dịch. Lỗi thì rollback. Không suy ra an toàn khi nhiều máy chủ cùng xử lý.
- Số V1…V4 của buổi là rev trong editions. Trường version của API mạng là seq lớn nhất của history trong một đợt. Hai đại lượng độc lập.

## Quyền trong bộ thử

| Người dùng giả | Được làm | Bị chặn |
|---|---|---|
| SV07, SV08 | Xem dòng của mình ở phiên bản đã công bố, gửi một phản ánh đang mở trên mỗi buổi, xem phản hồi của chính mình | Xem người khác, truy cập bảng lớp, tự đổi kết luận |
| gv5 hoặc gv6 | Xem và đề xuất thay đổi trong lớp được gán, đọc thống kê và lịch sử lớp | Động đến lớp khác, tự duyệt đề nghị |
| rv5 hoặc rv6 | Xem số lượng thay đổi và duyệt hoặc từ chối đề nghị đang hiệu lực của lớp được gán | Đọc chi tiết danh sách, duyệt lớp khác, duyệt lặp hay duyệt phiên bản cũ |

Người duyệt là vai trò do nhóm đề xuất. Cách xác minh thực tế, người chịu trách nhiệm, bằng chứng tối thiểu và thời hạn trả lời cần thống nhất trước khi dùng. Lý do trong bài thử là chuỗi có kiểm tra, chưa chứng minh được thao tác đối chiếu ngoài đời.

## Cách trình diễn B06

| Lần công bố | Nguồn | SV07 | SV08 |
|---|---|---|---|
| V1 | DD61 | VERIFIED lúc 08:09:59.000 | ABSENT, trống giờ |
| V2 | DD62 | ABSENT, trống giờ | ABSENT, trống giờ |
| V3 | Phục hồi V1, trỏ DD61 | VERIFIED, giữ đúng giờ V1 | ABSENT, trống giờ |
| V4 | DD61 và một điều chỉnh | Giữ nguyên | MANUAL, trống giờ sau phản ánh |

1. Đề nghị số 1 bị từ chối. Đề nghị 2 chọn DD62 được duyệt. Bản xem trước cho thấy một kết luận thay đổi và 39 dòng có giờ cũ bị thay hoặc mất khỏi bản đang xem. V1 vẫn đọc được.
2. Hai tác vụ duyệt đồng thời đề nghị 3 để phục hồi V1. Chỉ một V3 ra đời. SV08 gửi phản ánh. Không thể duyệt đề nghị 4 đổi toàn buổi khi phản ánh còn mở.
3. Giảng viên đề xuất MANUAL qua đề nghị 5. Sau phê duyệt, V4 giữ trống giờ của SV08. Đề nghị 4 sai phiên bản. Đóng phản ánh khác bằng KEEP có ghi lý do và giữ nguyên V4.
4. Thêm B07 có một UNCHECKED và một NO_RECORD. Toàn S5 có hai buổi, ba đợt, 42 lượt theo danh sách. Trong số đó 40 có mặt, 0 vắng và 2 chưa kết luận. Không cộng bốn bản B06 thành bốn buổi. Đóng rồi mở lại H2 để đọc lại kết quả.

## Biên dữ liệu và các phần còn thiếu

- Giới hạn 256 buổi, 16 đợt mỗi buổi, 128 phiên bản mỗi buổi, 2.048 sự kiện mỗi buổi. Tối đa 150 sinh viên một đợt. Trước khi triển khai cần phân trang, phân kỳ và chính sách lưu giữ. Phục hồi phiên bản nghiệp vụ không thay thế sao lưu CSDL.
- parseQR nhận đúng mẫu LTM2|LTM04|482106 với sid khớp và mã sáu chữ số. Không mở trang web, không cấp check-in ticket. Code thực tế vẫn do server kiểm hạn. diff đọc danh sách một cột student, 1–150 mã duy nhất từ SV01 đến SV150, tối đa 4.096 đơn vị UTF-16. Hàm trả các mã thêm và bớt, không sửa lớp.
- Khi đưa lên API phải suy ra danh tính và lớp từ phiên tin cậy, đọc dữ liệu bất biến từ server đã FINAL và kiểm tra phiên bản nguồn. Không lấy kết luận, quyền, danh sách hay giờ từ form người dùng. Cần giao diện, khóa truy cập, nhật ký truy cập dữ liệu nhạy cảm, kiểm tra nguồn và chính sách xử lý khi mất khóa.


## B08 đi từ CHECKIN tới khôi phục

[BridgeCheck](BridgeCheck.java) dựng phiên DD81 và DD82 trên Host, cơ sở mã hóa riêng cho ReviewBook và một danh sách buổi học cố định trong bộ thử. Đây là ca kết nối riêng, không phải dữ liệu B06. Xem [24 kết quả](evidence/bridge.txt) và [nhật ký](evidence/B08-audit.tsv).

1. Tài khoản SV01 giải mã chuỗi theo quy tắc QR. Không dùng camera. Client đăng nhập, lấy check-in ticket qua HTTPS, gửi CHECKIN qua UDP và xác minh ACK. Khi đối chiếu, SV01 lấy PIN qua HTTPS. Bộ thử gọi hàm xử lý của server để thực hiện thao tác của giảng viên. Hai đợt FULL đều chốt với SV01 VERIFIED. SV02 lần đầu MANUAL, lần sau ABSENT.
2. [FinalTransfer](FinalTransfer.java) nhận access token của chủ phiên và sid. Máy chủ tìm lớp và buổi trong lịch giả định. Chỉ được lấy kết quả qua Book.handle của GET /export, trực tiếp trong tiến trình. Nguồn từ server, không đọc file CSV do người dùng tải lên. Cột lý do có thể chứa dấu phẩy nên chỉ tách bốn dấu phẩy đầu, giữ lý do ở sổ gốc.
3. Nếu phiên OPEN hoặc REVIEW thì từ chối. Giảng viên khác dù cùng lớp không lấy được sổ. Khác lớp, sai lịch, gửi trùng hoặc đã đăng xuất đều bị chặn. Đợt sau ở trạng thái chờ. Mỗi thao tác ở đích là một giao dịch riêng, không hứa có một giao dịch phân tán cho hai tệp H2.
4. Reviewer dùng kho tài khoản Auth độc lập, ký challenge giống cách đăng nhập nội bộ. Token từ kho quản lý không thay thế token của chủ phiên và ngược lại. Phê duyệt đổi sang DD82 rồi khôi phục DD81 qua hai đề nghị. V3 lấy lại 08:00:00.000 của SV01, trả SV02 về MANUAL và không sinh giờ. DD82 giữ nguyên ABSENT. Mở lại H2 để kiểm tra.
5. Đây là kết nối cùng JVM. Không có endpoint quản lý sau FINAL, luồng duyệt trên điện thoại hay hệ thống SSO. Dữ liệu giờ chỉ là giờ trong ngày theo định dạng CSV. Trước khi dùng lâu dài phải gắn ngày, múi giờ, định danh học kỳ, quyền của cán bộ xử lý, giới hạn chờ, dữ liệu gốc có thể đối soát và cơ chế thử lại khi chuyển sổ bị gián đoạn.

