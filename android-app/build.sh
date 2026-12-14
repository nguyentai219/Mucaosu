#!/bin/sh
# Đóng gói APK "Mủ Cao Su Pro" BẢN ĐẦY ĐỦ (WebView chứa sẵn toàn bộ app web) bằng công cụ Android từ kho Ubuntu:
#   apt-get install android-sdk-platform-23 aapt apksigner zipalign dalvik-exchange
# Cách dùng: KEYSTORE=/đường/dẫn/mucaosu.keystore KS_PASS=... ./build.sh
# Mỗi bản mới: tăng versionCode (+1) và versionName (= số phiên bản web) trong AndroidManifest.xml, build, rồi phát hành:
#   cd /home/user/app-cap-nhat && TEN_APP="Mủ Cao Su Pro" TEN_FILE=MuCaoSuPro cong-cu/phat-hanh.sh mu-cao-su <apk> <versionName> <versionCode> "<ghi chú>"
set -e
cd "$(dirname "$0")"
SDK_JAR=/usr/lib/android-sdk/platforms/android-23/android.jar
: "${KEYSTORE:?Cần KEYSTORE}" "${KS_PASS:?Cần KS_PASS}"
rm -rf build && mkdir -p build/gen build/classes build/assets/Mucaosu/games build/assets/lib
# Trang web: lấy đúng các file app web đang dùng (thư mục gốc repo)
for f in index.html manifest.json logo.png logo-game.png icon-192.png icon-512.png apple-touch-icon.png splash.png; do cp ../$f build/assets/Mucaosu/; done
cp ../games/*.html build/assets/Mucaosu/games/
cp lib/supabase.js build/assets/lib/
aapt package -f -m -J build/gen -M AndroidManifest.xml -S res -A build/assets -I "$SDK_JAR" -F build/app.unsigned.apk
javac -nowarn -encoding UTF-8 -source 8 -target 8 -bootclasspath "$SDK_JAR" -d build/classes $(find src build/gen -name '*.java')
dalvik-exchange --dex --output=build/classes.dex build/classes
(cd build && aapt add app.unsigned.apk classes.dex >/dev/null)
zipalign -f 4 build/app.unsigned.apk build/app.aligned.apk
apksigner sign --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" --out build/MuCaoSuPro.apk build/app.aligned.apk
apksigner verify --print-certs build/MuCaoSuPro.apk
