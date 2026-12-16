# Thử máy khách trên Android Emulator

Đây là APK kiểm thử nội bộ, không có màn hình sử dụng. Không cài lên điện thoại cá nhân. Bản thử chỉ có quyền INTERNET, tắt sao lưu, tắt HTTP rõ, bật testOnly và debuggable để trao đổi tham số với bộ thử. Không tái sử dụng cấu hình này khi phát hành.

**Cấu hình đã kiểm tra.** Một máy ảo G4Lab chạy Android 11 API 30, Google APIs x86_64, 2 lõi, 1.536 MiB RAM. Dùng lại ảnh hệ thống có sẵn, không tạo snapshot. Cấu hình tham khảo ở config-example.ini. JDK 25.0.1, Android SDK Platform 36, Build Tools 36.0.0 và Platform Tools để biên dịch và cài. Tệp cấu hình máy ảo và SDK chưa nằm trong gói nguồn. Không cần máy ảo khi chỉ chạy bài thử desktop.

## Quy trình tái hiện

1. Tạo **máy ảo trống dành cho thử nghiệm** tên G4Lab bằng Android Studio hoặc avdmanager. Dùng thư mục riêng, đủ dung lượng đĩa. Không ghi đè tên hoặc cổng đang dùng. Hình ảnh hệ thống phải có sẵn. Nếu dùng hai bộ SDK, đặt tham số -Sdk trỏ tới bộ cung cấp platform-tools và build-tools. 
2. Từ thư mục nguồn, chạy các lệnh sau trong một phiên PowerShell. Thay SDK nếu đã cài ở nơi khác. Khi dùng Android Studio để tạo máy ảo, đóng riêng máy ảo đó trước khi chạy lệnh khởi động.

```powershell
$Sdk = "$env:LOCALAPPDATA\Android\Sdk"
$adb = "$Sdk\platform-tools\adb.exe"
$emu = "$Sdk\emulator\emulator.exe"
if (& $adb devices | Select-String 'emulator-5580') { throw 'Port already used' }
$vm = Start-Process -FilePath $emu -WindowStyle Hidden -PassThru -ArgumentList @(
  '-avd','G4Lab','-port','5580','-no-snapshot','-no-window','-no-audio',
  '-no-boot-anim','-gpu','swiftshader','-memory','1536','-cores','2',
  '-camera-front','none','-camera-back','none','-no-metrics'
)
& $adb -s emulator-5580 wait-for-device
& $adb -s emulator-5580 shell getprop sys.boot_completed
```

3. Chỉ tiếp tục khi sys.boot_completed trả 1. Nếu máy chưa xong, kiểm tra lại dòng getprop. Kiểm tra đúng tên máy ảo trước khi cài. Khóa ký APK mới được tạo và xóa mỗi lần biên dịch. Dùng máy ảo thử trống để tránh xung đột chữ ký của lần cài trước.

```powershell
if ((& $adb -s emulator-5580 emu avd name | Select-Object -First 1).Trim() -ne 'G4Lab') { throw 'Wrong AVD' }
.\android\Build-Lab.ps1 -Sdk $Sdk
& $adb -s emulator-5580 install -t .\build\android\lab-test.apk
.\Run.ps1 android -Sdk $Sdk
.\Run.ps1 edge -Sdk $Sdk
```

4. Đối chiếu kết quả mới trong build/run/evidence với [số đo gốc](../evidence/). Kết thúc riêng máy ảo vừa tạo, sau đó dọn dữ liệu thử của chính nó bằng Device Manager nếu không cần dùng lại. Không dừng các thiết bị khác hay ADB server.

```powershell
if ((& $adb -s emulator-5580 emu avd name | Select-Object -First 1).Trim() -eq 'G4Lab') {
  & $adb -s emulator-5580 emu kill
}
```

## Luồng thực hiện

Guest chỉ nhận máy ảo có đúng tên và cổng. Probe tạo khóa P-256 trong Android Keystore. Bộ thử đăng ký khóa công khai, gửi cấu hình một lần vào vùng dữ liệu riêng của APK thử, rồi Probe xóa tệp sau khi đọc. Client sử dụng HttpsURLConnection và DatagramSocket tới 10.0.2.2. Khóa ký không được đưa vào APK. Chứng thư máy chủ và mật khẩu thay đổi theo lần thử. Thiết bị thật cần quy trình đăng ký độc lập.

Lệnh edge chỉ dành cho máy thử bắt đầu với mặc định full và none. Lệnh đặt speed edge, delay 80:180, sau đó đưa về full và none trong finally. Đo cục bộ không chứng minh đường vòng 10.0.2.2 chịu độ trễ như cấu hình. Xem [các giới hạn](../docs/Do-luong.md).
