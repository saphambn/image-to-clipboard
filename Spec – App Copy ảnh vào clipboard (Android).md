# Spec – App Copy ảnh vào clipboard (Android)

Dec 16, 2026 · @Sa pham

## Mục tiêu và phạm vi

App Android tên **Copy ảnh** thêm một mục "Copy ảnh" vào bảng Share của hệ thống. Chọn mục đó thì ảnh được chép vào clipboard và app tự đóng, không hiện giao diện nào.

- **Thiết bị mục tiêu:** Samsung Galaxy S26 Ultra (One UI 8, Android 16); phải chạy được trên Android 10 trở lên.
- **Người dùng:** một người, cài APK thủ công (sideload), không phát hành lên Play Store.
- **Lý do:** bảng Share của One UI không có nút copy ảnh dùng chung cho mọi app.

## Yêu cầu chức năng

| ID | Yêu cầu | Chi tiết |
| --- | --- | --- |
| F1 | Nhận 1 ảnh từ Share | Intent `ACTION_SEND`, MIME `image/*`, ảnh nằm trong `EXTRA_STREAM`. |
| F2 | Nhận nhiều ảnh | Intent `ACTION_SEND_MULTIPLE`: đưa tất cả vào một `ClipData` (mỗi ảnh một item). Nhiều app đích chỉ dán ảnh đầu tiên; chấp nhận giới hạn này. |
| F3 | Giữ đúng định dạng | Giữ nguyên byte gốc, không nén lại. Hỗ trợ tối thiểu JPEG, PNG, WebP, GIF (giữ ảnh động), HEIC. |
| F4 | Ghi vào clipboard | `ClipData` với MIME đúng của từng ảnh, URI trỏ tới FileProvider của app. |
| F5 | Phản hồi | Android 13+: dựa vào popup "Đã sao chép" của hệ thống, không tự hiện Toast. Android 12 trở xuống: Toast "Đã copy ảnh". |
| F6 | Báo lỗi | Không đọc được ảnh, URI rỗng hoặc sai MIME: Toast "Không copy được ảnh" rồi đóng app. Không bao giờ crash. |
| F7 | Dọn cache | Mỗi lần copy mới, xoá ảnh cũ trong thư mục cache của app. Chỉ giữ ảnh của lần copy gần nhất. |
| F8 | Không có UI | Activity trong suốt, xử lý xong là gọi `finish()`. Không có màn hình chính, không icon ngoài launcher. |

## Yêu cầu phi chức năng và bảo mật

App không được xin bất kỳ quyền nào trong manifest, kể cả `INTERNET`. Agent phải kiểm tra manifest đã gộp (merged manifest) sau khi build.

- **Không mạng:** không có quyền `INTERNET`, không analytics, không crash reporting, không SDK quảng cáo.
- **Thư viện:** chỉ dùng AndroidX `core-ktx`. Không thêm thư viện nào khác.
- **Dữ liệu:** ảnh chỉ nằm trong `cacheDir` của app. FileProvider `exported=false`, chỉ cấp quyền đọc qua `grantUriPermissions`. Đặt `android:allowBackup="false"`.
- **Hiệu năng:** ảnh 20 MB copy xong dưới 1 giây trên S26 Ultra. Đọc ghi bằng stream, không nạp cả ảnh vào bộ nhớ, không decode thành Bitmap.
- **Luồng xử lý:** đọc ghi file chạy ngoài main thread (coroutine `Dispatchers.IO`), rồi quay lại main thread để ghi clipboard và `finish()`.
- **Kích thước APK:** dưới 2 MB, bật R8 minify và shrink resources ở bản release.

## Thiết kế kỹ thuật

Một module `app`, viết bằng Kotlin, không dùng Compose.

| Thông số | Giá trị |
| --- | --- |
| applicationId | `vn.personal.copyanh` |
| minSdk / targetSdk / compileSdk | 29 / 36 / 36 |
| Ngôn ngữ, build | Kotlin, Gradle Kotlin DSL, version catalog (`libs.versions.toml`) |
| JDK | 17 |

**Cấu trúc file:**

```
app/src/main/
  AndroidManifest.xml
  java/vn/personal/copyanh/CopyActivity.kt
  java/vn/personal/copyanh/ImageCopier.kt   // logic thuần, test được
  res/xml/file_paths.xml                    // <cache-path name="clip" path="clip/"/>
  res/values/strings.xml                    // app_name, share_label = "Copy ảnh"
  res/values/themes.xml                     // theme trong suốt, không animation
```

**Manifest:**

- `CopyActivity`: `exported=true`, theme trong suốt, `excludeFromRecents=true`, `noHistory=true`, `taskAffinity=""`. Hai intent-filter: `SEND` và `SEND_MULTIPLE`, cùng category `DEFAULT`, MIME `image/*`. Label = `share_label` để hiện trong bảng Share.
- `androidx.core.content.FileProvider`: authority `${applicationId}.files`, `exported=false`, `grantUriPermissions=true`.

**Luồng xử lý trong `CopyActivity.onCreate`:**

1. Lấy danh sách URI: `EXTRA_STREAM` (1 URI) hoặc `getParcelableArrayListExtra` (nhiều URI). Dùng `IntentCompat` để chạy được cả trước và sau Android 13. Không có URI nào thì chạy F6.
2. Xoá hết file trong `cacheDir/clip/` (F7).
3. Với mỗi URI: lấy MIME bằng `contentResolver.getType(uri)`, fallback về `intent.type`. Bỏ qua nếu MIME không bắt đầu bằng `image/`.
4. Suy đuôi file từ MIME bằng `MimeTypeMap` (fallback `.img`), chép stream sang `cacheDir/clip/img_<timestamp>_<index>.<ext>`. Đuôi đúng là bắt buộc vì FileProvider suy MIME từ đuôi file.
5. Lấy URI mới bằng `FileProvider.getUriForFile`.
6. Tạo `ClipData` với label "image": item đầu bằng `ClipData.newUri(contentResolver, ...)`, các item sau bằng `addItem`. Gọi `ClipboardManager.setPrimaryClip`.
7. Android 12 trở xuống thì hiện Toast (F5). Gọi `finish()`.

**Lý do phải chép sang cache:** URI do app nguồn gửi chỉ có quyền đọc tạm thời, cấp cho riêng app này. Nếu đưa thẳng URI đó vào clipboard, app đích sẽ không đọc được khi dán.

**`ImageCopier`:** tách riêng phần suy MIME, suy đuôi, đặt tên file, dọn cache thành hàm thuần, nhận `InputStream`/`File` để unit test không cần thiết bị.

## Build và CI

APK release được build bằng GitHub Actions và ký bằng một keystore cố định, để cài bản mới đè lên bản cũ mà không phải gỡ app.

- **Workflow** `.github/workflows/build.yml`: chạy khi push lên `main` và khi bấm tay (`workflow_dispatch`). Các bước: checkout → `actions/setup-java` (JDK 17, temurin) → `gradle/actions/setup-gradle` → `./gradlew lint testDebugUnitTest assembleRelease` → upload APK bằng `actions/upload-artifact`, tên `copy-anh-<versionName>.apk`.
- **Ký APK:** keystore lưu trong GitHub Secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. Workflow giải mã ra file tạm rồi truyền vào Gradle qua biến môi trường. Không commit keystore hay mật khẩu vào repo.
- **Khi chưa có secrets:** workflow vẫn chạy, build `assembleDebug` thay thế và ghi cảnh báo vào log.
- **Phiên bản:** `versionCode` = `github.run_number`, `versionName` = `1.0.<run_number>`.
- **Gradle wrapper:** commit kèm wrapper, bật kiểm tra checksum wrapper (`gradle/actions/wrapper-validation`).
- **README:** cách tạo keystore bằng `keytool`, cách thêm 4 secrets, cách tải APK từ trang Actions trên điện thoại và cài đặt.

## Tiêu chí nghiệm thu

Bản giao đạt khi CI xanh và các kiểm tra thủ công dưới đây đều qua trên S26 Ultra.

**Tự động (agent tự chạy):**

- [ ] `./gradlew lint testDebugUnitTest assembleRelease` chạy không lỗi.
- [ ] Unit test cho `ImageCopier`: suy đuôi từ MIME (jpeg, png, webp, gif, heic, MIME lạ), đặt tên file, dọn cache, chép stream giữ nguyên byte.
- [ ] Merged manifest không có `<uses-permission>` nào.
- [ ] APK release dưới 2 MB.

**Thủ công (trên S26 Ultra):**

- [ ] Mục "Copy ảnh" hiện trong bảng Share của Thư viện, Google Photos, Chrome, Zalo, Messenger.
- [ ] Copy từ Thư viện rồi dán vào Zalo, Messenger, Samsung Notes: ảnh hiện đúng.
- [ ] Copy ảnh GIF, dán vào Messenger: ảnh vẫn động.
- [ ] Copy ảnh HEIC chụp bằng camera: dán được vào app hỗ trợ HEIC.
- [ ] Ảnh vừa copy hiện trong khay clipboard của bàn phím Samsung.
- [ ] Chọn 3 ảnh và copy: không crash, ít nhất ảnh đầu dán được.
- [ ] Copy 5 lần liên tiếp: thư mục cache chỉ còn ảnh của lần cuối.
- [ ] Không thấy màn hình nào nháy lên, app không nằm trong danh sách ứng dụng gần đây.
- [ ] Cài bản build mới đè lên bản cũ thành công (cùng chữ ký).

## Ngoài phạm vi

- Copy video, file PDF hay văn bản.
- Lịch sử clipboard, màn hình cài đặt, widget.
- Chuyển đổi định dạng (ví dụ HEIC sang JPEG) hay nén ảnh.
- Phát hành lên Play Store hay F-Droid.
- Sửa việc một số app đích (như Google Docs) không nhận ảnh dán từ clipboard. Đây là giới hạn của app đích.
