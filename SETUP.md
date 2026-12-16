# Setup Guide — AI Game Assistant (Android Studio)

## Prerequisites
- **Android Studio Ladybug (2024.2+)** or newer
- **JDK 17**
- **Android SDK 34** (with Build-Tools 34.0.0 and Platform-Tools)
- **Physical Device**: Samsung Galaxy Note 9 (SM-N960U, Android 10 / API 29) with USB Debugging enabled

## Steps
1. Extract `AIGameAssistant_Android_Project.zip`.
2. Open the `AIGameAssistant` folder in Android Studio.
3. Copy `local.properties.example` to `local.properties` and verify `sdk.dir` points to your local Android SDK.
4. Click **Sync Project with Gradle Files** (uses Gradle 8.7 via `gradle-wrapper.properties`).
5. Run JVM unit tests:
   ```bash
   ./gradlew testDebugUnitTest
   ```
6. Connect your Galaxy Note 9 via USB and run instrumented tests:
   ```bash
   ./gradlew connectedDebugAndroidTest
   ```

## Optional: Cloud AI (Gemini / Firebase AI Logic)
- No API keys are hardcoded in this project.
- Cloud AI is **disabled by default**; all local game engines work 100% offline.
- To enable Cloud AI for rule explanation or unknown games, either integrate Firebase AI Logic (`google-services.json`, git-ignored) or supply a runtime Gemini API key in Settings with explicit user consent.

## Optional: Stockfish UCI Binary for Chess
- Bundle an `arm64-v8a` Stockfish binary in `app/src/main/jniLibs/arm64-v8a/libstockfish.so` and pass `applicationInfo.nativeLibraryDir + "/libstockfish.so"` to `StockfishUciBridge`.
