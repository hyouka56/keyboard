# Keyboard

Minimal Arabic/English Android keyboard written in Kotlin (Android 8+). Package `com.keyboard`. It requests no permissions and has no launcher icon: enable it in the system keyboard settings.

- Long-press comma: paste
- Long-press top row: numbers

Build with `./build.sh` (needs `kotlinc`, `aapt`, `zipalign`, `apksigner`, `r8.jar` (set `R8=path`). Release signing reads `KEYSTORE`, `KS_PASS`, `KEY_ALIAS`, `KEY_PASS`).
