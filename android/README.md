# DYLANDOS IPTV ULTIMATE - Android Edition

Complete Android/TV IPTV player with Xtream Codes API support, matching the Windows version's functionality and design.

## Features

- ✅ **Xtream Codes Integration** - Full API support for Live TV, VOD, and Series
- ✅ **ExoPlayer** - Smooth HLS/DASH/TS playback
- ✅ **Neon Cyan Theme** - Beautiful dark theme matching Windows version
- ✅ **Android TV Support** - Optimized for TV/Firestick with D-pad navigation
- ✅ **Room Database** - Local caching for offline access
- ✅ **Hilt DI** - Clean architecture with dependency injection
- ⏳ **MPV Player** - High-quality playback engine (integration pending)
- ⏳ **DVR Recording** - Background recording service (implementation pending)
- ⏳ **EPG Grid** - Cable-style electronic program guide (UI pending)

## Tech Stack

| Component | Technology | Version |
|-----------|-----------|---------|
| Language | Kotlin | 2.0.21 |
| UI | Jetpack Compose | 1.7+ |
| Architecture | MVVM + Clean | - |
| DI | Hilt | 2.51.1 |
| Player | Media3/ExoPlayer | 1.5.0 |
| Networking | Retrofit + OkHttp | 2.11 / 5.0 |
| Database | Room | 2.6.1 |
| Images | Coil | 2.7.0 |
| Min SDK | 21 (Android 5.0) | - |
| Target SDK | 34 (Android 14) | - |

## Project Structure

```
android/
├── app/
│   ├── build.gradle.kts          # App-level Gradle configuration
│   ├── proguard-rules.pro        # ProGuard rules for release
│   └── src/main/
│       ├── AndroidManifest.xml   # App manifest
│       ├── java/com/dylandos/iptv/ultimate/
│       │   ├── DylandosApp.kt    # Application class
│       │   ├── data/             # Data layer
│       │   │   ├── db/           # Room database
│       │   │   ├── model/        # Data models
│       │   │   └── network/      # Xtream API
│       │   ├── di/               # Dependency injection
│       │   ├── ui/               # UI layer
│       │   │   ├── navigation/   # Navigation graph
│       │   │   ├── screens/      # Feature screens
│       │   │   └── theme/        # Material3 theme
│       │   └── service/          # Background services
│       └── res/                  # Resources
│           ├── values/           # Strings, colors, themes
│           ├── drawable/         # Vector drawables
│           └── mipmap/           # Launcher icons
├── build.gradle.kts              # Project-level Gradle
├── settings.gradle.kts           # Gradle settings
└── gradle.properties             # Gradle properties
```

## Building the App

### Prerequisites

- **JDK 17** or higher
- **Android Studio** Hedgehog (2023.1.1) or newer
- **Android SDK** with API 34 installed
- **Gradle 8.7+** (included via wrapper)

### Build Debug APK

```bash
cd android
./gradlew assembleDebug
```

**Output Location:**
```
android/app/build/outputs/apk/debug/app-debug.apk
```

### Build Release APK

1. **Configure Signing** (first time only):

   Create `keystore.properties` in the `android/` folder:
   ```properties
   storeFile=path/to/your/keystore.jks
   storePassword=your_store_password
   keyAlias=your_key_alias
   keyPassword=your_key_password
   ```

2. **Build Release:**
   ```bash
   ./gradlew assembleRelease
   ```

**Output Location:**
```
android/app/build/outputs/apk/release/app-release.apk
```

### Install on Device

```bash
# Install debug APK
adb install app/build/outputs/apk/debug/app-debug.apk

# Install over USB (Firestick)
adb connect <firestick-ip>:5555
adb install app/build/outputs/apk/debug/app-debug.apk
```

## Configuration

### Xtream Codes Setup

1. Launch the app
2. Navigate to **Settings**
3. Enter your Xtream provider details:
   - **Server URL**: `http://your-server.com:port`
   - **Username**: Your username
   - **Password**: Your password
4. Tap **Save Configuration**
5. Return to Home and access Live TV, Movies, or Series

### Supported Formats

- **Live TV**: HLS (.m3u8), MPEG-TS (.ts), RTSP
- **VOD**: MP4, MKV, AVI (via ExoPlayer)
- **EPG**: XMLTV format

## Development

### Running in Android Studio

1. **Open Project**: `File > Open > android/`
2. **Sync Gradle**: Wait for initial sync to complete
3. **Select Device**: Choose emulator or connected device
4. **Run**: Click green play button or `Shift+F10`

### Key Files to Modify

| File | Purpose |
|------|---------|
| `XtreamRepository.kt` | API calls and stream URL generation |
| `PlayerScreen.kt` | Video player UI and controls |
| `Color.kt` | App color scheme |
| `strings.xml` | All user-facing text |
| `AndroidManifest.xml` | Permissions and components |

## Known Issues & Roadmap

### Current Limitations

- ❌ MPV player integration not yet implemented (ExoPlayer only)
- ❌ DVR recording service incomplete
- ❌ EPG grid UI placeholder only
- ❌ TV Series episode browser incomplete
- ❌ Search functionality pending
- ❌ Favorites sync not implemented

### Planned Features

- [ ] MPV player via `libmpv-android`
- [ ] Full DVR recording with OTG support
- [ ] EPG grid with cable-style time navigation
- [ ] Advanced player controls (audio sync, subtitles)
- [ ] Multi-profile support
- [ ] Chromecast support
- [ ] PiP (Picture-in-Picture) mode

## Troubleshooting

### Build Errors

**Issue**: `Execution failed for task ':app:checkDebugDuplicateClasses'`
**Solution**: Run `./gradlew clean` and rebuild

**Issue**: `Failed to resolve: androidx.compose.*`
**Solution**: Check internet connection and run `./gradlew --refresh-dependencies`

### Runtime Errors

**Issue**: "Not connected" error on Live TV screen
**Solution**: Configure Xtream credentials in Settings

**Issue**: Playback fails with "Playback error occurred"
**Solution**: 
1. Check stream URL format
2. Verify Xtream provider is online
3. Test stream in browser/VLC first

## License

© 2026 DYLANDOS IPTV ULTIMATE. All rights reserved.

---

**Version**: 1.0.0-ULTRA  
**Build Date**: April 18, 2026  
**Target Devices**: Android 5.0+ (Phone, Tablet, TV, Firestick)
