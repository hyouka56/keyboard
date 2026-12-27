#!/bin/sh
set -e
KC=${KC:-../kotlinc}; SDK=${SDK:-/usr/lib/android-sdk/platforms/android-23/android.jar}
R8=${R8:-../r8.jar}
rm -rf out; mkdir out
$KC/bin/kotlinc src -cp $SDK -jvm-target 1.8 -Xlambdas=class -Xsam-conversions=class -Xstring-concat=inline -no-reflect -d out/app.jar
cp $KC/lib/kotlin-stdlib.jar out/std.jar; zip -qd out/std.jar "META-INF/*"
# Only the service named in the manifest is an entry point; R8 drops whatever it does not reach.
cat > out/rules.pro <<'EOF'
-keep class com.keyboard.Ime
-dontobfuscate
-dontwarn kotlin.**
-dontwarn java.**
-dontwarn org.jetbrains.**
EOF
java -cp $R8 com.android.tools.r8.R8 --release --min-api 26 --lib $SDK --pg-conf out/rules.pro --output out out/app.jar out/std.jar
aapt package -f -M AndroidManifest.xml -S res -I $SDK -F out/raw.apk
(cd out && aapt add raw.apk classes.dex >/dev/null)
[ -f debug.keystore ] || keytool -genkeypair -keystore debug.keystore -storepass android -keypass android -alias d -keyalg RSA -validity 10000 -dname CN=Keyboard
# The app has no native code: an empty library per ABI limits each APK to that ABI.
echo 'void stub(void){}' > out/stub.c
for pair in arm64-v8a:aarch64-linux-gnu armeabi-v7a:arm-linux-gnueabihf; do
  abi=${pair%:*}; cc=${pair#*:}-gcc
  mkdir -p out/$abi/lib/$abi
  $cc -shared -nostdlib -fPIC -s -Wl,-z,max-page-size=16384 out/stub.c -o out/$abi/lib/$abi/libstub.so
  cp out/raw.apk out/$abi/raw.apk
  (cd out/$abi && zip -qr raw.apk lib)
  zipalign -f 4 out/$abi/raw.apk out/$abi/aligned.apk
  apk=out/Keyboard-$abi.apk
  apksigner sign --ks debug.keystore --ks-pass pass:android --v4-signing-enabled false --out $apk out/$abi/aligned.apk
  apksigner verify $apk
done
ls -l out/classes.dex out/Keyboard-*.apk
