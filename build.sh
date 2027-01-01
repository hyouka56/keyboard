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
-allowaccessmodification
-repackageclasses
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    static void check*(...);
}
-dontwarn org.jetbrains.annotations.**
EOF
java -cp $R8 com.android.tools.r8.R8 --release --min-api 26 --lib $SDK --pg-conf out/rules.pro --output out out/app.jar out/std.jar
aapt package -f -M AndroidManifest.xml -S res -I $SDK -F out/raw.apk
(cd out && aapt add raw.apk classes.dex >/dev/null)
# Release signing: KEYSTORE, KS_PASS, KEY_ALIAS, KEY_PASS. Without KEYSTORE a throwaway test key is used.
if [ -z "$KEYSTORE" ]; then
  KEYSTORE=out/test.keystore; KS_PASS=android; KEY_ALIAS=test; KEY_PASS=android
  keytool -genkeypair -keystore $KEYSTORE -storepass $KS_PASS -keypass $KEY_PASS -alias $KEY_ALIAS -keyalg RSA -validity 30 -dname CN=Test
fi
export KS_PASS KEY_PASS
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
  apksigner sign --ks "$KEYSTORE" --ks-pass env:KS_PASS --ks-key-alias "$KEY_ALIAS" --key-pass env:KEY_PASS --v4-signing-enabled false --out $apk out/$abi/aligned.apk
  apksigner verify $apk
done
ls -l out/classes.dex out/Keyboard-*.apk
