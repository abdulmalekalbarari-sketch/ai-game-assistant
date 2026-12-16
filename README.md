# AI Game Assistant — مساعد ألعاب تيليجرام الذكي

Native Android application (`com.aigameassistant.telegram`) built with **Kotlin**, **Jetpack Compose**, **Material 3 Glassmorphism UI**, **MediaProjection API**, **AccessibilityService**, and a **Hybrid Local/Cloud AI** architecture, optimized for **Samsung Galaxy Note 9 (SM-N960U) / Android 10 (API 29)**.

## Module Implementation & Testing Status

| Game Module | Arabic Name | Status | Notes |
|---|---|---|---|
| **Memory** | ذاكرة | `IMPLEMENTED` (JVM Unit-Tested Logic) | Complete 5×6 (30-card) visual memory, dHash+RGB histogram matching, 15s timer + safety margin, 3-timeout tracking, 8-pair win detection, Visual Debug Grid. Requires real-device calibration & validation on Galaxy Note 9. |
| **Similarity** | تشابة | `IMPLEMENTED` | Configurable NxM visible-tile pairwise visual similarity matcher (distinct from Memory). |
| **Chess** | شطرنج | `EXPERIMENTAL` | Full 8×8 legal move generator, Alpha-Beta local search, optional Stockfish UCI bridge. |
| **Ludo** | لودو | `EXPERIMENTAL` | Configurable `LudoRuleset`, safe-square & capture tactical evaluator. |
| **UNO** | أونو | `EXPERIMENTAL` | Configurable `UnoRuleset`, HSV active-color detector, legal play & draw logic. |
| **Tower** | البرج | `EXPERIMENTAL` | Moving-block velocity tracker with touch-latency lead compensation. |
| **Rope Pull** | شد الحبل | `EXPERIMENTAL` | Configurable rapid-tap burst generator with automatic round-end stop. |
| **Ninja** | النينجا | `EXPERIMENTAL` | Frame-diff target tracker with red/dark hazard avoidance. |
| **Thorns** | أشواك | `CALIBRATION_REQUIRED` | Inspects calibrated ROI only; does not fabricate unverified rules. |
| **Unknown Games** | وضع الاكتشاف | `IMPLEMENTED` | Detects interactive zones, builds `CustomGameProfile`, blocks Automatic Mode until Assisted Mode validation passes. |

## Environment Verification Note
This source repository was authored and statically audited in a headless Linux sandbox without an Android SDK, Gradle binary, or attached Galaxy Note 9 device. Compilation, APK signing, and physical-device verification on SM-N960U must be performed using Android Studio or the Android Command-Line Tools as documented in `SETUP.md` and `BUILD_AND_SIGN_APK.md`.
