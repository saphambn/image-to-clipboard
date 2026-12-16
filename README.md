# Copy ảnh

App Android thêm mục **"Copy ảnh"** vào bảng Share của hệ thống. Chọn mục đó thì ảnh được
chép vào clipboard và app tự đóng, không hiện giao diện nào. Sau đó dán ảnh vào bất kỳ app nào
(Zalo, Messenger, Samsung Notes...) hoặc lấy lại từ khay clipboard của bàn phím.

- Không xin quyền nào (kể cả Internet), không thư viện nào ngoài AndroidX `core-ktx`.
- Giữ nguyên byte gốc: JPEG, PNG, WebP, GIF (vẫn động), HEIC/HEIF, AVIF... không nén lại.
- Chọn nhiều ảnh: tất cả vào một clip; nhiều app đích chỉ dán ảnh đầu tiên.
- Android 10 trở lên (minSdk 29), target Android 16 (SDK 36).

Đặc tả gốc: [`Spec – App Copy ảnh vào clipboard (Android).md`](<Spec – App Copy ảnh vào clipboard (Android).md>).

## Cấu trúc

```
app/src/main/
  AndroidManifest.xml
  java/vn/personal/copyanh/CopyActivity.kt   // nhận intent Share, chép ảnh, ghi clipboard
  java/vn/personal/copyanh/ImageCopier.kt    // logic thuần: MIME, đuôi file, tên file, chép stream, dọn cache
  res/xml/file_paths.xml                     // FileProvider: cacheDir/clip/
app/src/test/.../ImageCopierTest.kt          // unit test JVM
scripts/verify-build.sh                      // kiểm tra merged manifest + kích thước APK
.github/workflows/build.yml                  // CI build + ký APK
```

## Build trên máy

Cần JDK 17 và Android SDK (platform 36). Tạo `local.properties` với `sdk.dir=...` nếu chưa đặt
`ANDROID_HOME`.

```bash
./gradlew lint testDebugUnitTest assembleRelease
scripts/verify-build.sh release
```

Không đặt biến môi trường ký thì APK release ra dạng `*-release-unsigned.apk` (không cài được).
Muốn ký ở máy, đặt các biến giống CI:

```bash
export KEYSTORE_FILE=/đường/dẫn/copy-anh.jks KEYSTORE_PASSWORD=... KEY_ALIAS=copyanh KEY_PASSWORD=...
./gradlew assembleRelease
```

## Ký APK trên GitHub Actions

APK được ký bằng một keystore cố định để **cài bản mới đè lên bản cũ** mà không phải gỡ app.
Mất keystore thì không cập nhật đè được nữa: hãy sao lưu file `.jks` và mật khẩu ở nơi an toàn
(trình quản lý mật khẩu), **không** commit vào repo.

### 1. Tạo keystore bằng `keytool` (làm một lần)

```bash
keytool -genkeypair -v \
  -keystore copy-anh.jks \
  -alias copyanh \
  -keyalg RSA -keysize 4096 \
  -validity 36500 \
  -dname "CN=Copy anh"
```

`keytool` hỏi mật khẩu keystore và mật khẩu key (có thể đặt giống nhau).

### 2. Thêm 4 secrets

Mã hoá keystore sang base64:

```bash
base64 -i copy-anh.jks | tr -d '\n' | pbcopy      # macOS: copy vào clipboard
# Linux: base64 -w0 copy-anh.jks
```

Trên GitHub: repo → **Settings → Secrets and variables → Actions → New repository secret**, thêm:

| Secret | Giá trị |
| --- | --- |
| `KEYSTORE_BASE64` | chuỗi base64 ở trên |
| `KEYSTORE_PASSWORD` | mật khẩu keystore |
| `KEY_ALIAS` | `copyanh` (alias đã đặt khi tạo) |
| `KEY_PASSWORD` | mật khẩu key |

Hoặc dùng `gh`:

```bash
base64 -i copy-anh.jks | tr -d '\n' | gh secret set KEYSTORE_BASE64
gh secret set KEYSTORE_PASSWORD
gh secret set KEY_ALIAS --body copyanh
gh secret set KEY_PASSWORD
```

Khi chưa có đủ 4 secrets, workflow vẫn chạy nhưng build **bản debug** (ký bằng debug key của
máy CI, mỗi lần một khác) và ghi cảnh báo vào log. Bản debug không cài đè được lên bản release.

### 3. Phiên bản

`versionCode` = số lần chạy workflow (`github.run_number`), `versionName` = `1.0.<run_number>`.
Workflow chạy khi push lên `main` hoặc bấm tay ở tab **Actions → Build APK → Run workflow**.

## Tải và cài APK trên điện thoại

1. Mở GitHub trên trình duyệt điện thoại (đăng nhập), vào repo → tab **Actions**.
2. Chọn lần chạy mới nhất có dấu ✓ xanh của workflow **Build APK**.
3. Kéo xuống mục **Artifacts**, bấm `copy-anh-1.0.<N>.apk` để tải. GitHub luôn đóng gói
   artifact thành file **.zip**.
4. Mở app **My Files (Tệp của bạn)** → Downloads, bấm vào file zip để giải nén, rồi bấm vào file `.apk`.
5. Lần đầu, Android hỏi cho phép cài từ nguồn này: bật **Cho phép từ nguồn này** cho My Files
   (hoặc trình duyệt), quay lại và bấm **Cài đặt**.
6. Nếu Google Play Protect cảnh báo app lạ: chọn **Thêm chi tiết → Vẫn cài đặt**.

App không có icon ngoài màn hình chính. Mở bất kỳ ảnh nào → **Chia sẻ** → **Copy ảnh**.
Trên One UI, nếu không thấy ngay, kéo bảng Share sang phải hoặc bấm giữ để ghim mục "Copy ảnh".

Cài bản mới: tải APK mới và cài như trên; Android sẽ hỏi **Cập nhật** (cùng chữ ký nên không
cần gỡ bản cũ).

## Kiểm tra thủ công trên máy

```bash
# Xem ảnh đang nằm trong cache (chỉ còn ảnh của lần copy cuối):
adb shell run-as vn.personal.copyanh ls -l cache/clip     # chỉ chạy được với bản debug
```

Không thử được bằng `adb shell am start ... file://...`: app không có quyền đọc bộ nhớ, nên chỉ đọc
được ảnh mà app nguồn cấp quyền qua bảng Share. Hãy test bằng bảng Share thật.

Log lỗi (nếu có) nằm dưới tag `CopyAnh`: `adb logcat -s CopyAnh`.
