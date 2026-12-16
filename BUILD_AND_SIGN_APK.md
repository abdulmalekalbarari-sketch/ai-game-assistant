# APK Build & Signing Instructions

## 1. Build a Debug APK (for Galaxy Note 9 Testing)
From Android Studio: **Build > Build Bundle(s) / APK(s) > Build APK(s)**

Or from the terminal:
```bash
./gradlew assembleDebug
```
Output: `app/build/outputs/apk/debug/app-debug.apk`

Install directly onto Samsung Galaxy Note 9 via ADB:
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## 2. Build a Signed Release APK
1. Generate a release keystore (keep it private, never commit it):
   ```bash
   keytool -genkey -v -keystore release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias aigameassistant
   ```
2. In Android Studio: **Build > Generate Signed App Bundle / APK > APK**, select `release.jks`, choose `release` build variant, and enable V1 + V2 signing (required for Android 10 compatibility).
3. Or configure signing via environment variables in `app/build.gradle.kts` and run:
   ```bash
   ./gradlew assembleRelease
   ```
Output: `app/build/outputs/apk/release/app-release.apk`

## 3. Galaxy Note 9 (Android 10 / API 29) Verification Checklist
- [ ] Launch app and verify Arabic RTL layout + Dark Glass / Light Glass theme switch.
- [ ] Open **Control** screen -> tap **Start** -> confirm explicit MediaProjection disclosure & system prompt -> verify persistent notification with **Stop** button appears.
- [ ] Open **Settings > Accessibility > Installed services** -> enable **AI Game Assistant Touch Automation**.
- [ ] Open Telegram Mini App **Memory (ذاكرة)** -> open **Calibration** -> align normalized 5×6 board box -> test in **Assisted Mode** first before switching to **Automatic Mode**.
