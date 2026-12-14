# Hướng dẫn cho Claude — dự án Mủ Cao Su Pro

PWA ghi chép mua bán mủ cao su, chạy trên GitHub Pages tại `/Mucaosu/`. Toàn bộ app nằm trong một file
`index.html` (HTML + CSS + JS nội tuyến); `sw.js` là Service Worker; `manifest.json` là thông tin cài đặt app.

## Quy trình làm việc (bắt buộc)

1. Sau mỗi lần chỉnh sửa và kiểm tra xong: **tự động đưa lên GitHub**, không cần hỏi — commit lên nhánh
   phát triển, push, tạo pull request vào `main` rồi gộp, để GitHub Pages đăng bản mới và app trên điện
   thoại tự cập nhật. Đồng thời tự làm mọi thay đổi cần thiết khác trên GitHub để app chạy ổn định
   (VD: repo `nguyentai219/nguyentai219.github.io`, kiểm tra GitHub Pages đã đăng xong).
2. **Gói file nén mới nhất**: sau khi gộp vào `main`, chạy `./dong-goi.sh <thư mục scratchpad> [thư mục
   chứa khoá ký nếu có]` rồi gửi file `.zip` cho người dùng tải về (gồm web app, APK, mã nguồn APK,
   assetlinks.json và khoá ký nếu có trong phiên).
   **Gửi kết quả luôn gồm 2 loại file** (áp dụng cho MỌI dự án của người dùng): (a) **file nén `.zip`** chứa toàn bộ dữ
   liệu; (b) **từng file `.apk` gửi riêng** (APK app, APK game, APK quản trị... bản mới nhất có thay đổi) để người dùng mở cài
   thử trực tiếp trên điện thoại, không phải giải nén. Lần cập nhật nào có APK thay đổi thì gửi APK đó riêng.
3. Sau đó **báo lại** đã sửa những gì, đã kiểm tra ra sao và đã đưa lên GitHub (kèm link pull request).
4. **Hỏi người dùng còn muốn chỉnh sửa gì nữa không.**
5. Trả lời người dùng bằng tiếng Việt.

## Tách biệt dữ liệu giữa các dự án (bắt buộc, áp dụng cho mọi dự án code/văn bản)

Người dùng có thể dùng chung 1 tài khoản GitHub/Supabase cho nhiều dự án, nhưng **các dự án không liên quan
tuyệt đối không được dùng chung cơ sở dữ liệu**, tránh chồng lấn làm hỏng dữ liệu app và dữ liệu đồng bộ:

- **Supabase**: mỗi dự án dùng project/bảng/bucket riêng. Không đọc/ghi bảng của dự án khác; khi dùng
  chung 1 project thì bảng, hàm, bucket phải có tiền tố riêng của app.
- **Trình duyệt**: các app trên `nguyentai219.github.io` (Mủ Cao Su, Lãi Suất, Quản Lý Heo...) dùng chung
  localStorage/IndexedDB/Cache Storage của tên miền. Khoá lưu trữ phải có tiền tố riêng của app
  (không dùng khoá chung chung kiểu `setting_...` cho app mới). Service Worker chỉ được xoá/đọc cache có tiền tố
  của chính app (Mủ Cao Su: `mu-cao-su-`), chỉ xử lý request trong đường dẫn của app.
- **Google Drive/đồng bộ khác**: thư mục, tên file sao lưu riêng cho từng app.
- Trước khi thêm khoá lưu trữ, bảng, thư mục đồng bộ mới: kiểm tra không trùng với app khác.
- Mủ Cao Su: trong `index.html` **không dùng `localStorage`/`sessionStorage` trực tiếp** — dùng `MCS_LS`/`MCS_SS`
  (cùng cách dùng, tự thêm tiền tố `mcs_` khi lưu trên máy). Tên khoá logic (cũng là `data_key` trên Supabase)
  giữ không tiền tố. Khoá của app khác liệt kê ở `MCS_OTHER_APP_KEY_RE` — thêm app mới thì bổ sung vào đây.

## Đánh số phiên bản

Theo quy tắc `Z.X.Y` ghi ở đầu `README.md`. Mỗi lần cập nhật tăng đúng 1 bước và đổi ở đủ các vị trí.
X và Y mỗi số chỉ 1 chữ số (0–9), **không bao giờ dùng `2.7.10`**: `2.7.9` → **`2.8.0`**; `2.9.9` → **`3.1.0`**
(X quay về 1, Y về 0). Các vị trí cần đổi:

- `index.html`: `<title>`, `logo-ver`, 2 dòng phiên bản trong màn "Hướng dẫn sử dụng".
- `sw.js`: hằng `CACHE` — bắt buộc đổi, vì app trên điện thoại chỉ tự cập nhật khi `sw.js` thay đổi.
- **Không** ghi số phiên bản vào `manifest.json`.

Sau khi đổi, `grep` số cũ để chắc không sót. Thêm 1 dòng vào bảng "Lịch sử phiên bản" trong `README.md`
(dòng mới nhất ở trên cùng).

## Kiểm tra trước khi báo xong

- `node --check sw.js` và kiểm tra cú pháp các khối `<script>` nội tuyến trong `index.html`.
- Khi cần, chạy thử bằng Playwright (Chromium có sẵn): phục vụ thư mục cha qua HTTP sao cho app nằm ở
  đường dẫn `/Mucaosu/`, mở `index.html` và kiểm tra không có lỗi JS.

## App Android (APK)

Thư mục `android-twa/` chứa mã nguồn APK dạng Trusted Web Activity: APK chỉ mở trang
`https://nguyentai219.github.io/Mucaosu/` trong Chrome, nên sửa web **không** cần build lại APK.
Chỉ build lại khi đổi tên/biểu tượng/màu của app Android (tăng `versionCode` trong `AndroidManifest.xml`),
bằng `android-twa/build.sh`, rồi chép APK mới vào `android-twa/release/MuCaoSu.apk` (bản dùng để phát hành,
cũng tải được ở `https://nguyentai219.github.io/Mucaosu/android-twa/release/MuCaoSu.apk`). Bắt buộc ký bằng đúng khoá cũ (`mucaosu.keystore`, người dùng giữ — không
bao giờ đưa khoá vào repo), nếu không APK mới không cài đè được và Chrome sẽ hiện lại thanh địa chỉ.
File xác minh `assetlinks.json` nằm ở repo `nguyentai219/nguyentai219.github.io` (thư mục `.well-known/`,
cần file `.nojekyll`).

## APK bản đầy đủ "Mủ Cao Su Pro" (từ v3.4.6)

Thư mục `android-app/`: APK WebView **chứa sẵn** toàn bộ app web (index.html, games, logo, `lib/supabase.js`) — chạy cả khi
mất mạng, trang phục vụ ở `https://appassets.androidplatform.net/Mucaosu/`, gói `io.github.nguyentai219.mucaosupro`, ký
`mucaosu.keystore`. Cầu nối `window.MCSAndroid` (mã máy theo ANDROID_ID, cập nhật app, chia sẻ / lưu / in file, xoay ngang game).
Vì trang nằm trong APK nên **mỗi bản web mới đều phải build + phát hành APK** để máy dùng APK nhận được:
1. `android-app/AndroidManifest.xml`: `versionCode` +1, `versionName` = số phiên bản web (VD 3.4.7).
2. `KEYSTORE=... KS_PASS=... android-app/build.sh` (tự chép file web từ thư mục gốc vào APK).
3. Phát hành tự cập nhật: `cd /home/user/app-cap-nhat && TEN_APP="Mủ Cao Su Pro" TEN_FILE=MuCaoSuPro cong-cu/phat-hanh.sh mu-cao-su
   <apk> <versionName> <versionCode> "<ghi chú>"` (repo `nguyentai219/App-cap-nhat`, thêm vào phiên bằng add_repo quyền push;
   không `--bat-buoc` trừ khi người dùng yêu cầu). Updater.java / UpdateProvider.java chép nguyên từ `cong-cu/*.java.mau` của repo đó.
4. Gửi người dùng `.zip` + file `.apk` riêng. Bài thử tự cập nhật: bai-thu-cap-nhat (stub Android + máy chủ giả, 10 tình huống).

## Bản quyền kiểm tra trên máy chủ (từ v3.4.6)

Mã gia hạn MG1 6 số + mật khẩu gia hạn 16 số chỉ kiểm tra trên Supabase (`mcs_lic_sync`, `mcs_lic_redeem`,
`supabase/mcs-ban-quyen-gui-loi.sql`). **Bản SQL trên GitHub không chứa khoá bí mật** (giá trị `__KHOA_MG1__`); bản đầy đủ
(`mcs-ban-quyen-gui-loi-DAY-DU.sql`) chỉ gửi trực tiếp cho người dùng. Không bao giờ đưa lại khoá bí mật / tiền tố mật khẩu vào
index.html. Khoá anon không đọc / ghi được `device_trials`; công cụ quản trị (email nguyentai219@gmail.com) vẫn ghi như cũ.
Gửi lỗi: bảng `mcs_bug_reports` + `mcs_customer_names` (tiền tố `mcs_`).

## Game APK riêng (Xếp Bài Nhện)

Game APK riêng của người dùng **không đưa lên GitHub** (không thêm vào repo này): mã nguồn giữ ngoài repo, chỉ gửi file
`.apk`/`.zip` trực tiếp cho người dùng — mỗi lần cập nhật gửi cả file `.zip` đầy đủ lẫn file `.apk` riêng để cài thử ngay.
Ngoại lệ (theo yêu cầu người dùng từ v3.3.5): **bản web** của game Vườn Quả Phòng Thủ, Xếp Gạch, Xếp Bài nằm trong
`games/*.html` để chơi trong "Khu vực trò chơi" của app. Chỉ đưa file HTML game (đã bỏ bản quyền riêng/khoá bí mật/máy chủ
của bản APK); APK, vỏ APK, khoá ký, công cụ tạo kho ván vẫn giữ ngoài repo. Đầu mỗi file game có đoạn `window.Android`
giả lập + `MCSG_LS` (khoá lưu `mcsg_`) — khi cập nhật game từ bản APK mới, giữ lại đoạn này.

## App quản trị (công cụ tính mã gia hạn)

App quản trị Mủ Cao Su (vỏ APK + file công cụ `cong-cu-tinh-ma-MG1-*.html` chứa khoá bí mật tính mã gia hạn)
**không đưa lên GitHub** (không thêm vào repo này, kể cả mã nguồn vỏ APK): giữ ngoài repo, chỉ gửi file `.html`/`.apk`/`.zip`
trực tiếp cho người dùng. Thư mục `android-admin/` và `android-xepbai/` đã bị chặn trong `.gitignore`.
App này chỉ chạy trên máy của người quản trị. **Mỗi lần cập nhật app quản trị** (công cụ tính mã hoặc vỏ APK): tăng
`versionCode`/`versionName`, build lại APK (`ADMIN_HTML=... KEYSTORE=... KS_PASS=... ./build.sh` trong mã nguồn vỏ APK giữ ngoài repo)
rồi **gửi APK quản trị mới nhất (file `.apk` riêng, không nén) cho người dùng cùng với báo cáo kết quả**.
