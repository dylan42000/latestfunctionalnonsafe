# DYLANDOS IPTV ULTIMATE - Android Quick Reference

## Version: 1.5.0-ULTRA | MPV-First | Firestick 4K Optimized

---

## 🎯 BUILD COMMANDS (After Gradle Wrapper Fix)

```bash
cd android

# Firestick Release (Fire TV Stick 4K)
./gradlew assembleFirestickRelease

# Premium Release (High-end devices)
./gradlew assemblePremiumRelease

# Both
./gradlew assembleFirestickRelease assemblePremiumRelease
```

**Or use build scripts:**
- Windows: `build_android.bat`
- Linux/macOS: `./build_android.sh`

---

## 📦 APK OUTPUT LOCATIONS

```
app/build/outputs/apk/firestick/release/app-firestick-release.apk
app/build/outputs/apk/premium/release/app-premium-release.apk
```

---

## 🔧 GRADLE WRAPPER FIX (REQUIRED FIRST)

**Quick Fix:**
1. Download: https://services.gradle.org/distributions/gradle-8.2-bin.zip
2. Extract ZIP
3. Copy `gradle-8.2/lib/plugins/gradle-wrapper.jar`
4. Paste to `android/gradle/wrapper/gradle-wrapper.jar`

**Or:** See `GRADLE_WRAPPER_FIX.md` for other methods

---

## 🎮 FIRESTICK INSTALLATION

### ADB Method:
```bash
adb connect <firestick-ip>:5555
adb install -r app-firestick-release.apk
```

### Downloader App Method:
1. Enable "Apps from Unknown Sources" on Firestick
2. Install "Downloader" from Amazon App Store
3. Enter APK URL (upload to Dropbox first)
4. Install

---

## 🎬 MPV BUFFERING PROFILES

### Live TV (Low Latency):
- cache-secs: **5**
- demuxer-max-bytes: **16 MB**
- Use: IPTV channels, HLS streams

### VOD (Deep Buffering):
- cache-secs: **60** (forced)
- demuxer-max-bytes: **150 MB** ← Critical for 4K
- Use: Movies, Series, high-bitrate MKV

---

## 📊 BUILD VARIANTS

| Variant | ABI | Target | APK Size |
|---------|-----|--------|----------|
| Firestick | armeabi-v7a | Fire TV Stick 4K | ~25-30 MB |
| Premium | arm64-v8a | Shield, Chromecast | ~30-35 MB |

---

## ✅ FEATURE CHECKLIST

- ✅ MPV-first playback (matches Windows)
- ✅ Dual buffering profiles (Live vs VOD)
- ✅ 100% D-pad navigation
- ✅ Animated focus indicators
- ✅ DVR screen (Active/Completed/Scheduled)
- ✅ Neon cyan theme
- ✅ Two build variants
- ✅ Version 1.5.0-ULTRA

---

## 🐛 TROUBLESHOOTING

**"Could not find GradleWrapperMain"**  
→ Download gradle-wrapper.jar (see above)

**"MPV library not found"**  
→ Add `libmpv-android.aar` to `app/libs/` (optional, falls back to ExoPlayer)

**"Build failed: Missing SDK"**  
→ Install Android SDK 34 via Android Studio

---

## 📁 KEY FILES CREATED/MODIFIED

### New Files:
- `ui/screens/dvr/DvrScreen.kt` - DVR management screen
- `ui/components/TvFocusable.kt` - D-pad focus system
- `player/MpvPlayerManager.kt` - MPV dual profiles
- `build_android.bat` - Windows build script
- `build_android.sh` - Linux/macOS build script
- `ANDROID_BUILD_GUIDE.md` - Full build guide
- `GRADLE_WRAPPER_FIX.md` - Fix instructions
- `FINAL_ANDROID_SUMMARY.md` - Complete overview
- `ota-update-1.5.0-ULTRA.json` - OTA update JSON

### Modified Files:
- `app/build.gradle.kts` - v1.5.0, dual variants
- `ui/navigation/Navigation.kt` - Added DVR route
- `ui/screens/home/HomeScreen.kt` - D-pad focus + DVR tile
- `ui/screens/livetv/LiveTvScreen.kt` - D-pad focus
- `ui/screens/dvr/DvrScreen.kt` - D-pad focus

---

## 🎬 NEXT STEPS

1. Fix Gradle wrapper
2. (Optional) Add MPV library to `app/libs/`
3. Build APKs: `./gradlew assembleFirestickRelease assemblePremiumRelease`
4. Upload to Dropbox
5. Update OTA JSON with real links
6. Sideload to Firestick 4K

---

**For complete details:** See `FINAL_ANDROID_SUMMARY.md`
