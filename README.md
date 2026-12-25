# Meong Translate

**Meong Translate** is a **100% Offline-First** live comic translation overlay for Android (Android 10+ / API 29+, optimized for Android 11–15).

## Highlights
- **100% On-Device & Private:** Powered by Google ML Kit Text Recognition v2 and On-Device Translation — no cloud API keys, no image uploads, and zero background network calls.
- **Zero Red Screen-Recording Timer:** Uses `AccessibilityService.takeScreenshot()` by default on Android 11+ (1-tap Start, 0% GPU streaming, instant scroll hide, and 100% solid opaque speech-bubble overlays). Includes an optional **Compatibility capture (MediaProjection)** switch for Canvas/OpenGL apps.
- **6 Source Languages -> English:** Korean, Spanish, Japanese, Portuguese, French, and Italian with an in-app **Offline Language Pack Manager** (download or delete ~30 MB packs anytime) and **Zero-Restart Hot-Swap** from the floating pill.
- **Comic-Aware Typesetting:** Automatic bubble background color matching (`#000000` / `#FFFFFF` / median poster RGB), hyphenated line-break joining, OCR digit-in-word sanitization, vertical watermark filtering, and live font scale (`85%–125%`).

---

## Sideload Installation Guide (Android 13–15)

1. Download the latest `MeongTranslate-vX.Y.Z-arm64.apk` from **GitHub Releases** and install it on your phone.
2. Open **Meong Translate** and grant **Display over other apps** and **Notifications**.
3. **Enable Accessibility Service (Android 13–15 Restricted Settings):**
   - Because the APK is sideloaded, Android 13+ initially locks Accessibility toggles for sideloaded apps.
   - Go to **Settings -> Apps -> Meong Translate**, tap the **three-dot menu (⋮)** in the top-right corner, and tap **Allow restricted settings** (confirm with PIN/fingerprint).
   - Return to **Meong Translate**, tap **Enable** on **Accessibility capture & overlay**, and turn ON **Meong Translate Capture & Scroll**.
4. *(Recommended for Samsung / Xiaomi / Oppo / Vivo)* Tap **Allow** on **Battery optimization** -> set to **Unrestricted** so the OS does not kill the Accessibility Service in the background.
5. Download your desired offline language pack(s), tap **Start Live Translate**, and open your comic reader or browser.

---

## Automated GitHub Releases Setup

1. Update `GITHUB_REPO` in `app/build.gradle.kts` (`defaultConfig`) from `"<USERNAME>/<REPO>"` to your GitHub repository slug (e.g. `"yourname/meong-translate"`).
2. Add the following **Repository Secrets** in GitHub (**Settings -> Secrets and variables -> Actions**):

| Secret Name | Value |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | Base64-encoded contents of `keystore/meong-translate-release.jks` |
| `RELEASE_STORE_PASSWORD` | Keystore password |
| `RELEASE_KEY_ALIAS` | `meong_release` |
| `RELEASE_KEY_PASSWORD` | Key password |

3. Push a version tag to build, test, sign, and publish automatically:
   ```bash
   git tag v1.0.0
   git push origin v1.0.0
   ```
