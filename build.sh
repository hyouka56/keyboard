#!/bin/sh
set -e
KC=${KC:-../kotlinc}; SDK=${SDK:-/usr/lib/android-sdk/platforms/android-23/android.jar}
rm -rf out; mkdir out
$KC/bin/kotlinc src -cp $SDK -jvm-target 1.8 -Xlambdas=class -Xsam-conversions=class -Xstring-concat=inline -no-reflect -d out/app.jar
cp $KC/lib/kotlin-stdlib.jar out/std.jar; zip -qd out/std.jar "META-INF/*"
dalvik-exchange --dex --min-sdk-version=26 --output=out/classes.dex out/app.jar out/std.jar
aapt package -f -M AndroidManifest.xml -S res -I $SDK -F out/raw.apk
(cd out && aapt add raw.apk classes.dex >/dev/null)
zipalign -f 4 out/raw.apk out/aligned.apk
[ -f debug.keystore ] || keytool -genkeypair -keystore debug.keystore -storepass android -keypass android -alias d -keyalg RSA -validity 10000 -dname CN=Hyouka
apksigner sign --ks debug.keystore --ks-pass pass:android --out out/HyoukaKeyboard.apk out/aligned.apk
apksigner verify -v out/HyoukaKeyboard.apk | head -4
