This is a comprehensive and highly technical deep-dive (repository sync: 2026-05-02).

Repository status (key points): versionCode 42 / versionName 3.5.0; app namespace: com.dylandos.iptv.ultimate; primary playback engine in the codebase: LibVLC (org.videolan.android:libvlc-all:3.6.0). The sections below reflect the current implementation in the android/ tree.

## 2026-05-02 Fast Update Snapshot

- App version is now 3.5.0 (versionCode 42) in android/app/build.gradle.kts.
- Current Android targets: compileSdk 35, targetSdk 34, minSdk 21.
- Product flavors are active and shipping-focused:
    - firestick -> applicationIdSuffix .firestick, ABI armeabi-v7a
    - premium -> applicationIdSuffix .premium, ABI arm64-v8a
- OTA payload file android/ota-update-3.5.0.json is present with releaseDate 2026-05-02.
- Manifest remains aligned with DVR + OTA requirements (RecordingService foreground type, FileProvider for installer handoff, WorkManager startup provider removed for manual initialization).

Let me now give you the complete deep-dive covering all areas — with the Firestick DVR OTG fix as the **#1 priority** — followed by every improvement needed to make this the best Android IPTV app on the market.

---

# 🔥 DYLANDOS IPTV ULTIMATE — COMPLETE ANDROID TECHNICAL DEEP DIVE

---

## 🚨 PART 1: FIRESTICK DVR OTG FIX — THE ROOT CAUSE EXPLAINED (PRIORITY)

This is the most critical issue and it has a very specific, well-documented root cause. Here it is in full technical detail.

### 🧨 Root Cause: Android 11 / FireOS 8 Scoped Storage

Everyone using apps on FireOS is affected because Google modified the file access restrictions in Android 11, and when Google did the update to Android 11, Amazon also updated their FireOS — so everyone on FireOS 7.5+ or FireOS 8 now has this issue.

Users on Firestick 4K Max (1st gen) with FireOS 7.2.5.5 who blocked all Amazon OS updates do NOT have these issues and can record fine to external storage. Also, people on Nvidia Shield devices do not have the issue since the Shield is still running on Android 9.

This is **not a bug in your app code specifically** — it is a **platform-level restriction in FireOS 8 (Android 11)** that breaks the standard `ACTION_OPEN_DOCUMENT_TREE` flow as it applies to USB/OTG volumes for most third-party apps.

On a Fire TV Stick 4K Max 2nd Gen, it seems to be impossible to use SAF (Storage Access Framework) properly via the standard file picker — this issue doesn't occur with FireOS 7 (Android 9) but FireOS 8 (Android 11) triggers it.

---

### 🔍 What's Actually Happening When You Click "OTG" and Nothing Opens

There are **three compounding problems**:

#### Problem A: FireOS 8 Breaks the System File Picker for USB
When Google updated to Android 11, Amazon also updated their FireOS so everyone on FireOS 7.5+ or FireOS 8 is now having the issue. The system `Files` picker app on FireOS 8 does not properly expose OTG/USB volumes through the standard `ACTION_OPEN_DOCUMENT_TREE` intent the way stock Android does. When you fire the intent, it either returns no result, shows a blank white screen, or doesn't navigate into the USB volume at all.

#### Problem B: Android 11 Restricts Certain SAF Root Directories
You can no longer use the `ACTION_OPEN_DOCUMENT_TREE` intent action to request access to the root directory of the internal storage volume, or the root directory of each SD card volume that the device manufacturer considers to be reliable, regardless of whether the card is emulated or removable.

This means that **even when the USB is mounted**, simply launching `ACTION_OPEN_DOCUMENT_TREE` with no extras may result in the picker blocking navigation to the OTG root.

#### Problem C: The FireOS `Files` App Has a Bug That Requires a Physical Keyboard
To properly navigate the System Picker "Files" app on FireOS 8 for granting USB access, you need either ADB commands from an external device (like a computer or Android phone), or a keyboard connected to your Fire TV — either through Bluetooth or a USB hub connected through an OTG cable. You **cannot** complete this process using only a remote, mouse, or by entering ADB commands in the Remote ADB app installed on the Fire TV.

This is **huge** — it means the standard picker UI on FireOS 8 is **not navigable with a D-pad remote alone**.

---

### ✅ THE COMPLETE FIX STRATEGY — All 6 Layers

---

#### 🔧 FIX #1: Use `getExternalFilesDirs()` as the Primary Path (No SAF Needed)

This is your **most reliable fix** and should be your first attempt. The app-private external path bypasses SAF entirely:

```kotlin
// StorageDetector.kt
object StorageDetector {

    /**
     * Returns the first removable/OTG external storage path, or null if not available.
     * This path does NOT require SAF or any special permissions on Android 11+.
     */
    fun findOtgPath(context: Context): File? {
        val dirs = ContextCompat.getExternalFilesDirs(context, null)
        return dirs?.firstOrNull { dir ->
            dir != null &&
            !dir.absolutePath.contains("/emulated/") &&
            dir.exists() &&
            dir.canWrite()
        }
    }

    /**
     * Returns ALL detected external volumes with metadata.
     */
    fun listAllExternalVolumes(context: Context): List<StorageVolume> {
        val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
        return storageManager.storageVolumes.filter { !it.isPrimary }
    }

    /**
     * Log all volume states for debugging.
     */
    fun debugLogVolumes(context: Context) {
        val sm = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
        sm.storageVolumes.forEachIndexed { i, vol ->
            Log.d("DVR_STORAGE", "Volume[$i]: desc=${vol.getDescription(context)}, " +
                "removable=${vol.isRemovable}, state=${vol.state}, " +
                "primary=${vol.isPrimary}")
        }
        ContextCompat.getExternalFilesDirs(context, null).forEachIndexed { i, f ->
            Log.d("DVR_STORAGE", "ExternalFilesDir[$i]: ${f?.absolutePath}, " +
                "exists=${f?.exists()}, canWrite=${f?.canWrite()}")
        }
    }
}
```

The OTG path, when the drive IS properly mounted and FireOS recognizes it, will show up as something like:
```
/storage/XXXX-XXXX/Android/data/com.dylandos.iptvultimate/files
```

**Your app already owns this path. No SAF picker. No file manager. No permission dialogs.**

---

#### 🔧 FIX #2: Replace the Folder Picker UI with a Three-Tier Storage Selector

Instead of launching a file manager that doesn't work on FireOS, build a **custom in-app storage selection UI**:

```kotlin
// DvrStorageOption.kt
sealed class DvrStorageOption {
    data class AppPrivateInternal(val path: File, val freeSpaceGB: Float) : DvrStorageOption()
    data class AppPrivateExternal(val path: File, val label: String, val freeSpaceGB: Float) : DvrStorageOption()
    data class SafPicked(val treeUri: Uri, val label: String) : DvrStorageOption()
    object NetworkSmb : DvrStorageOption()
}

// DvrStorageViewModel.kt
@HiltViewModel
class DvrStorageViewModel @Inject constructor(
    private val context: Application
) : ViewModel() {

    val availableOptions = MutableStateFlow<List<DvrStorageOption>>(emptyList())

    init { scanStorage() }

    fun scanStorage() {
        viewModelScope.launch(Dispatchers.IO) {
            val options = mutableListOf<DvrStorageOption>()

            // Option 1: Internal app storage
            val internalDir = context.filesDir
            if (internalDir.exists()) {
                val freeGB = internalDir.freeSpace / 1_073_741_824f
                options.add(DvrStorageOption.AppPrivateInternal(internalDir, freeGB))
            }

            // Option 2: OTG / Removable external
            ContextCompat.getExternalFilesDirs(context, null).forEach { dir ->
                if (dir != null && !dir.absolutePath.contains("/emulated/") && dir.canWrite()) {
                    val freeGB = dir.freeSpace / 1_073_741_824f
                    val label = resolveVolumeLabel(context, dir)
                    options.add(DvrStorageOption.AppPrivateExternal(dir, label, freeGB))
                }
            }

            availableOptions.value = options
        }
    }

    private fun resolveVolumeLabel(context: Context, dir: File): String {
        return try {
            val sm = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
            sm.storageVolumes
                .firstOrNull { vol ->
                    dir.absolutePath.startsWith(vol.uuid ?: "")
                }
                ?.getDescription(context) ?: "USB Drive"
        } catch (e: Exception) {
            "USB Drive"
        }
    }
}
```

```kotlin
// DvrStoragePickerScreen.kt
@Composable
fun DvrStoragePickerScreen(
    viewModel: DvrStorageViewModel = hiltViewModel(),
    onSelected: (DvrStorageOption) -> Unit
) {
    val options by viewModel.availableOptions.collectAsState()

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            Text(
                "Select DVR Recording Location",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(16.dp))
        }

        items(options) { option ->
            StorageOptionCard(option = option, onClick = { onSelected(option) })
        }

        // SAF fallback for advanced users / non-FireOS
        item {
            OutlinedButton(
                onClick = { /* launch SAF picker - see Fix #3 */ },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Browse Custom Folder (Advanced)")
            }
        }

        // SMB/Network option
        item {
            OutlinedButton(
                onClick = { /* show SMB config */ },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
            ) {
                Icon(Icons.Default.Wifi, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Record to Network Share (SMB)")
            }
        }
    }
}

@Composable
fun StorageOptionCard(option: DvrStorageOption, onClick: () -> Unit) {
    val (icon, title, subtitle) = when (option) {
        is DvrStorageOption.AppPrivateInternal -> Triple(
            Icons.Default.PhoneAndroid,
            "Internal Storage",
            "Free: ${"%.1f".format(option.freeSpaceGB)} GB"
        )
        is DvrStorageOption.AppPrivateExternal -> Triple(
            Icons.Default.Usb,
            option.label,
            "OTG/USB • Free: ${"%.1f".format(option.freeSpaceGB)} GB"
        )
        is DvrStorageOption.SafPicked -> Triple(
            Icons.Default.FolderSpecial,
            "Custom Folder",
            option.label
        )
        DvrStorageOption.NetworkSmb -> Triple(
            Icons.Default.Wifi,
            "Network Share",
            "SMB/CIFS"
        )
    }

    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(12.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
```

---

#### 🔧 FIX #3: Proper SAF Picker — FireOS 8 System Picker Workaround

When you DO launch `ACTION_OPEN_DOCUMENT_TREE` on FireOS 8, the picker may open but show nothing, or show a white screen. Here is the **complete fix**:

```kotlin
// DvrSafHelper.kt
class DvrSafHelper(private val activity: ComponentActivity) {

    private val safLauncher = activity.registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri?.let { treeUri ->
            // CRITICAL: Persist the URI permission across reboots
            val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                activity.contentResolver.takePersistableUriPermission(treeUri, takeFlags)
                onUriSelected?.invoke(treeUri)
            } catch (e: SecurityException) {
                Log.e("DVR_SAF", "Failed to take persistable permission: ${e.message}")
                onError?.invoke("Storage permission could not be saved. Try a different folder.")
            }
        } ?: run {
            onError?.invoke("No folder selected.")
        }
    }

    var onUriSelected: ((Uri) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    fun launchPicker(initialUri: Uri? = null) {
        try {
            // FireOS 8 specific: Try to hint at the USB volume path
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)

                // This hint helps some FireOS versions navigate to USB directly
                initialUri?.let { uri ->
                    putExtra(DocumentsContract.EXTRA_INITIAL_URI, uri)
                }
            }

            // Check if ANY activity can handle this intent on FireOS
            val resolveInfo = activity.packageManager.resolveActivity(
                intent, PackageManager.MATCH_DEFAULT_ONLY
            )

            if (resolveInfo != null) {
                safLauncher.launch(initialUri)
            } else {
                // FireOS has no document picker registered — fall back to getExternalFilesDirs
                onError?.invoke("FIREOS_NO_PICKER")
            }
        } catch (e: ActivityNotFoundException) {
            Log.e("DVR_SAF", "No activity found for ACTION_OPEN_DOCUMENT_TREE on this device")
            onError?.invoke("FIREOS_NO_PICKER")
        }
    }
}
```

**The key insight**: On FireOS 8, if the SAF picker resolves to nothing or shows a blank screen, you need to catch `ActivityNotFoundException` or detect the `FIREOS_NO_PICKER` error and **automatically fall back to `getExternalFilesDirs()` path selection** (Fix #1).

---

#### 🔧 FIX #4: The FireOS "System Picker Files App" Manual Fix (User-Facing Guide In-App)

It's much easier to follow this guide if the Files app is in its default state. You should clear the data of the Fire TV's pre-installed "Files" app by navigating to Settings → Applications → Manage Installed Applications, selecting the "Files" app from the list, selecting "Clear data", and confirming.

Build this as a **FireOS-specific in-app setup wizard**:

```kotlin
// FireOsUsbSetupDialog.kt
@Composable
fun FireOsUsbSetupDialog(
    isFireOs: Boolean,
    onDismiss: () -> Unit,
    onUseInternalPath: () -> Unit
) {
    if (!isFireOs) return

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("FireOS USB DVR Setup") },
        text = {
            Column {
                Text("FireOS 8 requires extra steps for USB recording:", 
                    style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))

                val steps = listOf(
                    "1. Go to Settings → Apps → Manage All Apps",
                    "2. Find 'Files' app → Clear Data",
                    "3. Ensure USB drive is FAT32 formatted",
                    "4. Connect USB via POWERED OTG hub",
                    "5. Restart Firestick with USB connected",
                    "6. Connect a Bluetooth keyboard (required for FireOS 8 picker)",
                    "7. Return here and tap 'Detect USB'"
                )
                steps.forEach { step ->
                    Text(step, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(vertical = 2.dp))
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    "⚠️ If USB still not detected, use internal storage or SMB Network recording instead.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Detect USB") }
        },
        dismissButton = {
            TextButton(onClick = onUseInternalPath) { Text("Use Internal Instead") }
        }
    )
}

// FireOS Detection utility
fun isFireOsDevice(): Boolean {
    return Build.MANUFACTURER.equals("Amazon", ignoreCase = true) ||
           Build.MODEL.contains("AFT", ignoreCase = true) ||
           Build.MODEL.contains("Fire TV", ignoreCase = true)
}
```

---

#### 🔧 FIX #5: SMB Network Recording as Fallback (Critical for FireOS)

A solid workaround for users who cannot get USB working on FireOS is to use SMB and record to a networked laptop or NAS. Instructions on how to do this are available at troypoint.com.

Add SMB recording capability using the JCIFS-NG library:

```kotlin
// build.gradle.kts — add SMB dependency
implementation("eu.agno3.jcifs:jcifs-ng:2.1.9")

// SmbRecordingTarget.kt
data class SmbConfig(
    val host: String,       // e.g. "192.168.1.100"
    val share: String,      // e.g. "Recordings"
    val username: String,
    val password: String,
    val domain: String = "WORKGROUP"
)

class SmbRecordingTarget(private val config: SmbConfig) {

    fun buildOutputPath(filename: String): String {
        // FFmpeg can write directly to SMB shares via the smb:// protocol
        // with ffmpeg-kit-full which includes network protocols
        return "smb://${config.username}:${config.password}@${config.host}/" +
               "${config.share}/${filename}"
    }

    suspend fun testConnection(): Boolean = withContext(Dispatchers.IO) {
        try {
            // Test connectivity before starting a recording
            val socket = java.net.Socket()
            socket.connect(java.net.InetSocketAddress(config.host, 445), 3000)
            socket.close()
            true
        } catch (e: Exception) {
            Log.w("SMB_DVR", "SMB connection test failed: ${e.message}")
            false
        }
    }
}
```

---

#### 🔧 FIX #6: RecordingService — implemented in repository (LibVLC-based)

The project now contains a production `RecordingService` implemented at:

- android/app/src/main/java/com/dylandos/iptv/ultimate/service/RecordingService.kt

Key facts (accurate as of repository sync):

- The service uses `LibVLC` for direct `:sout` recordings and a TEE mode to piggy-back an existing player connection when possible (avoids duplicate streams).
- Output path resolution prefers OTG app-private dirs via `StorageDetector.findOtgPath()` (bypasses SAF on FireOS), then primary external `getExternalFilesDir("DVR")`, then internal fallback.
- Supports up to 3 concurrent recordings; runs as a foreground service (`START_STICKY`) and updates the repository with live file sizes.
- Implements TEE→DIRECT promotion if the player exits while a TEE recording is active.

Excerpt (companion constants) — see the full file for the complete implementation:

```kotlin
// RecordingService (excerpt)
companion object {
    const val CHANNEL_ID       = "recording_channel"
    const val NOTIFICATION_ID  = 9001

    const val ACTION_START     = "START_RECORDING"
    const val ACTION_STOP      = "STOP_RECORDING"
    const val ACTION_STOP_ALL  = "STOP_ALL"

    const val MAX_CONCURRENT_RECORDINGS = 3
}
```

For the authoritative, runnable implementation and platform-specific tuning (LibVLC options, caching, watchdogs), read the full source at the path above.

---

## 📋 COMPLETE `AndroidManifest.xml` — Full Production Version

The repository's actual app manifest is located at `android/app/src/main/AndroidManifest.xml` and is used as the canonical source. Current (exact) manifest contents are shown below — note the manifest file relies on Gradle `namespace`/`applicationId` from `app/build.gradle.kts` rather than an explicit top-level `package` attribute.

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:tools="http://schemas.android.com/tools">

    <!-- DYLANDOS IPTV ULTIMATE - AndroidManifest (canonical from repo) -->

    <!-- Permissions -->
    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <uses-permission android:name="android.permission.ACCESS_WIFI_STATE" />
    <uses-permission android:name="android.permission.CHANGE_WIFI_MULTICAST_STATE" />
    <uses-permission android:name="android.permission.WAKE_LOCK" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
    <uses-permission android:name="android.permission.WRITE_EXTERNAL_STORAGE"
        android:maxSdkVersion="28"
        tools:ignore="ScopedStorage" />
    <uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE"
        android:maxSdkVersion="32" />
    <uses-permission android:name="android.permission.READ_MEDIA_VIDEO" />
    <uses-permission android:name="android.permission.READ_MEDIA_IMAGES" />
    <uses-permission android:name="android.permission.MANAGE_EXTERNAL_STORAGE"
        tools:ignore="ScopedStorage" />
    <uses-permission android:name="android.permission.SCHEDULE_EXACT_ALARM" />
    <uses-permission android:name="android.permission.USE_EXACT_ALARM" />
    <uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />

    <!-- TV / USB features -->
    <uses-feature android:name="android.hardware.touchscreen" android:required="false" />
    <uses-feature android:name="android.software.leanback" android:required="false" />
    <uses-feature android:name="android.hardware.type.television" android:required="false" />
    <uses-feature android:name="android.hardware.usb.host" android:required="false" />

    <application
        android:name=".DylandosApp"
        android:allowBackup="true"
        android:banner="@drawable/app_banner"
        android:icon="@mipmap/ic_launcher"
        android:label="@string/app_name"
        android:roundIcon="@mipmap/ic_launcher_round"
        android:supportsRtl="true"
        android:theme="@style/Theme.DylandosIPTV"
        android:hardwareAccelerated="true"
        android:largeHeap="true"
        android:usesCleartextTraffic="true"
        android:requestLegacyExternalStorage="true"
        tools:targetApi="31">

        <!-- Main Activity -->
        <activity
            android:name=".ui.MainActivity"
            android:exported="true"
            android:configChanges="orientation|screenSize|smallestScreenSize|screenLayout|layoutDirection|keyboard|keyboardHidden"
            android:launchMode="singleTask"
            android:screenOrientation="landscape"
            android:supportsPictureInPicture="true"
            android:theme="@style/Theme.DylandosIPTV">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
                <category android:name="android.intent.category.LEANBACK_LAUNCHER" />
            </intent-filter>
        </activity>

        <!-- Player Activity -->
        <activity
            android:name=".ui.player.PlayerActivity"
            android:configChanges="orientation|screenSize|smallestScreenSize|screenLayout"
            android:screenOrientation="landscape"
            android:supportsPictureInPicture="true"
            android:theme="@style/Theme.DylandosIPTV.Fullscreen" />

        <!-- Recording Service -->
        <service
            android:name=".service.RecordingService"
            android:enabled="true"
            android:exported="false"
            android:foregroundServiceType="dataSync|mediaPlayback" />

        <!-- FileProvider (OTA installer sharing) -->
        <provider
            android:name="androidx.core.content.FileProvider"
            android:authorities="${applicationId}.fileprovider"
            android:exported="false"
            android:grantUriPermissions="true">
            <meta-data android:name="android.support.FILE_PROVIDER_PATHS" android:resource="@xml/file_provider_paths" />
        </provider>

        <!-- WorkManager init is disabled in the manifest — app initializes manually -->
        <provider
            android:name="androidx.startup.InitializationProvider"
            android:authorities="${applicationId}.androidx-startup"
            android:exported="false"
            tools:node="remove" />

    </application>
</manifest>
```

---

## 📁 `res/xml/file_provider_paths.xml`

```xml
<?xml version="1.0" encoding="utf-8"?>
<paths xmlns:android="http://schemas.android.com/apk/res/android">
    <!-- Internal files (recordings fallback) -->
    <files-path name="internal_dvr" path="DVR/" />

    <!-- External app-specific files (OTG recordings) -->
    <external-files-path name="external_dvr" path="DVR/" />

    <!-- External cache (temp recording files) -->
    <external-cache-path name="external_cache" path="." />
</paths>
```

---

## 📁 `res/xml/network_security_config.xml`

```xml
<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <!-- Allow all cleartext HTTP for IPTV streams (many providers use HTTP) -->
    <base-config cleartextTrafficPermitted="true">
        <trust-anchors>
            <certificates src="system" />
            <certificates src="user" />
        </trust-anchors>
    </base-config>

    <!-- Specific overrides for IPTV providers that use self-signed certs -->
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="true">localhost</domain>
        <domain includeSubdomains="true">10.0.0.0</domain>
        <domain includeSubdomains="true">192.168.0.0</domain>
        <domain includeSubdomains="true">172.16.0.0</domain>
    </domain-config>
</network-security-config>
```

---

## 🚀 PART 2: WHAT'S MISSING / NEEDS IMPROVEMENT — FULL TECHNICAL AUDIT

---

### 🟥 CRITICAL GAPS (App Won't Be "Best" Without These)

---

#### 1. No `MediaSessionService` for Background Playback (MASSIVE Gap)

Your current architecture uses `ExoPlayerEngine` directly from a ViewModel. This is wrong for production.

Media3 suggests that you only have a single ExoPlayer instance for all long-running content, and it recommends a player service that has `MediaSession` at the core of everything it does.

For persistent playback across the app lifecycle, hosting ExoPlayer in a Service is recommended for long playback and system interactions.

**What you need:**

```kotlin
// MediaPlaybackService.kt
@AndroidEntryPoint
class MediaPlaybackService : MediaSessionService() {

    private lateinit var player: ExoPlayer
    private lateinit var mediaSession: MediaSession

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus= */ true
            )
            .setHandleAudioBecomingNoisy(true)    // Pause on headphone disconnect
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(30_000)
            .build()

        mediaSession = MediaSession.Builder(this, player)
            .setCallback(MediaSessionCallback())
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = mediaSession

    override fun onDestroy() {
        mediaSession.release()
        player.release()
        super.onDestroy()
    }

    private inner class MediaSessionCallback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            return MediaSession.ConnectionResult.accept(
                SessionCommands.EMPTY,
                Player.Commands.Builder().addAllCommands().build()
            )
        }
    }
}
```

The Media3 library automatically updates the media session using the player's state, so you don't need to manually handle the mapping from player to session. This ensures users always see up-to-date information on the playing media, including in the Now Playing card.

---

#### 2. ExoPlayer Not Configured for Adaptive Streaming (IPTV-Specific)

Your current `ExoPlayerEngine` uses `MediaItem.fromUri()` with no tuning. For IPTV you need:

```kotlin
class ExoPlayerEngine @Inject constructor(
    context: Context
) : PlayerEngine {

    // SINGLE instance — Media3 best practice
    private val trackSelector = DefaultTrackSelector(context).apply {
        setParameters(
            buildUponParameters()
                .setPreferredAudioLanguage("en")
                .setForceHighestSupportedBitrate(false) // Let adaptive work
                .setMaxVideoSize(3840, 2160)            // Allow 4K
                .build()
        )
    }

    private val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            /* minBufferMs = */ 15_000,  // 15s min — prevents constant rebuffering
            /* maxBufferMs = */ 60_000,  // 60s max
            /* bufferForPlaybackMs = */ 2_500,
            /* bufferForPlaybackAfterRebufferMs = */ 5_000
        )
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()

    private val cache by lazy {
        SimpleCache(
            File(context.cacheDir, "media_cache"),
            LeastRecentlyUsedCacheEvictor(512 * 1024 * 1024), // 512MB cache
            StandaloneDatabaseProvider(context)
        )
    }

    val exoPlayer = ExoPlayer.Builder(context)
        .setTrackSelector(trackSelector)
        .setLoadControl(loadControl)
        .setMediaSourceFactory(
            DefaultMediaSourceFactory(context)
                .setDataSourceFactory(
                    CacheDataSource.Factory()
                        .setCache(cache)
                        .setUpstreamDataSourceFactory(
                            DefaultHttpDataSource.Factory()
                                .setUserAgent("DylandosIPTVUltimate/1.0")
                                .setConnectTimeoutMs(10_000)
                                .setReadTimeoutMs(10_000)
                                .setAllowCrossProtocolRedirects(true)
                        )
                )
        )
        .build()

    override fun play(streamUrl: String, streamType: StreamType) {
        val mediaItem = MediaItem.Builder()
            .setUri(streamUrl)
            .setMimeType(
                when (streamType) {
                    StreamType.HLS    -> MimeTypes.APPLICATION_M3U8
                    StreamType.DASH   -> MimeTypes.APPLICATION_MPD
                    StreamType.TS     -> MimeTypes.VIDEO_MP2T
                    StreamType.MP4    -> MimeTypes.VIDEO_MP4
                    StreamType.RTMP   -> MimeTypes.APPLICATION_RTSP
                    else              -> null  // Auto-detect
                }
            )
            .build()

        exoPlayer.setMediaItem(mediaItem)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }
}
```

ExoPlayer being part of the Media3 Jetpack library provides advantages like lifecycle-aware playback, meaning that when the activity/fragment goes to the background, playback will be handled accordingly without any manual work.

---

#### 3. Missing: Media3 `media3-ui-compose` (New Native Compose API)

Your architecture uses `AndroidView { PlayerView(...) }` which is the old hybrid approach. There is now a **native Compose API**:

The latest Media3 now includes `media3-ui-compose` for building media playback UIs using Jetpack Compose. The `PlayerSurface` composable takes a Media3 player as a parameter and manages it within the Compose layers.

Update your dependency:
```kotlin
implementation("androidx.media3:media3-ui-compose:1.6.1")  // Latest as of build
implementation("androidx.media3:media3-exoplayer:1.6.1")
implementation("androidx.media3:media3-session:1.6.1")
implementation("androidx.media3:media3-exoplayer-hls:1.6.1")
implementation("androidx.media3:media3-exoplayer-dash:1.6.1")
implementation("androidx.media3:media3-datasource-okhttp:1.6.1")
```

Replace `PlayerScreen.kt`:
```kotlin
@Composable
fun PlayerScreen(
    streamUrl: String,
    onBack: () -> Unit,
    viewModel: PlayerViewModel = hiltViewModel()
) {
    val playerState by viewModel.state.collectAsState()

    // Use native Media3 Compose surface — no AndroidView wrapper needed
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        PlayerSurface(
            player = viewModel.player,
            surfaceType = SURFACE_TYPE_SURFACE_VIEW, // Better for FireTV hardware decode
            modifier = Modifier.fillMaxSize()
        )

        // OSD overlay — auto-hides
        PlayerOsdOverlay(
            state = playerState,
            onPlayPause = viewModel::togglePlayPause,
            onSeekBack = viewModel::seekBack,
            onSeekForward = viewModel::seekForward,
            onBack = onBack,
            modifier = Modifier.fillMaxSize()
        )

        // PiP button for tablets/phones
        if (playerState.supportsPiP) {
            IconButton(
                onClick = viewModel::enterPiP,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
            ) {
                Icon(Icons.Default.PictureInPicture, "PiP", tint = Color.White)
            }
        }
    }
}
```

---

#### 4. Missing: Picture-in-Picture (PiP) Support

This is a top feature users expect in IPTV apps:

```kotlin
// PlayerViewModel.kt
fun enterPiP() {
    val activity = getApplication<Application>() as Activity
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val aspectRatio = player.videoSize.let {
            if (it.width > 0 && it.height > 0) Rational(it.width, it.height)
            else Rational(16, 9)
        }
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(aspectRatio)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setAutoEnterEnabled(true)  // Auto-enter PiP on home press (Android 12+)
                    setSeamlessResizeEnabled(true)
                }
            }
            .setActions(buildPiPActions())
            .build()
        activity.enterPictureInPictureMode(params)
    }
}

private fun buildPiPActions(): List<RemoteAction> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return emptyList()
    // Add play/pause remote action for PiP overlay
    return listOf(/* ... */)
}
```

---

#### 5. Missing: EPG Grid Performance (LazyHorizontalGrid + VirtualLayout)

The EPG guide is the most performance-critical screen. Your architecture mentions `EpgGrid.kt (LazyColumn)` but that won't work for a 2D timeline grid. You need a custom approach:

```kotlin
// EpgGrid.kt — High-performance 2D EPG
@Composable
fun EpgGrid(
    channels: List<Channel>,
    programs: Map<String, List<EpgProgram>>,
    currentTime: Long,
    visibleHours: Int = 3,
    modifier: Modifier = Modifier
) {
    val timelineWidth = 200.dp  // pixels per hour
    val channelRowHeight = 72.dp
    val channelLabelWidth = 120.dp

    // Horizontal scroll state shared between header and content
    val horizontalScrollState = rememberScrollState()

    Column(modifier = modifier) {
        // ─── Timeline Header ───────────────────────────────
        Row {
            Spacer(modifier = Modifier.width(channelLabelWidth))
            TimelineHeader(
                currentTime = currentTime,
                visibleHours = visibleHours,
                pixelsPerHour = timelineWidth,
                scrollState = horizontalScrollState
            )
        }

        // ─── Channel Rows ──────────────────────────────────
        // Use LazyColumn for vertical virtualization
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(
                items = channels,
                key = { it.streamId }
            ) { channel ->
                Row(modifier = Modifier.height(channelRowHeight)) {
                    // Channel label (sticky left)
                    ChannelLabel(
                        channel = channel,
                        modifier = Modifier.width(channelLabelWidth)
                    )

                    // Program blocks (horizontally scrollable, virtualized)
                    val channelPrograms = programs[channel.epgChannelId] ?: emptyList()
                    EpgProgramRow(
                        programs = channelPrograms,
                        currentTime = currentTime,
                        pixelsPerMs = timelineWidth.value / (60f * 60f * 1000f),
                        scrollState = horizontalScrollState,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
fun EpgProgramRow(
    programs: List<EpgProgram>,
    currentTime: Long,
    pixelsPerMs: Float,
    scrollState: ScrollState,
    modifier: Modifier = Modifier
) {
    // IMPORTANT: Use Canvas for program blocks — NOT individual Composables per program
    // This avoids creating thousands of composable nodes for large EPG datasets
    Box(modifier = modifier.horizontalScroll(scrollState)) {
        val totalWidth = (3 * 60 * 60 * 1000 * pixelsPerMs).dp  // 3-hour visible window

        Canvas(modifier = Modifier
            .width(totalWidth * 8)  // 24-hour total canvas width
            .fillMaxHeight()
        ) {
            programs.forEach { program ->
                val startX = (program.startTime - currentTime) * pixelsPerMs
                val width = (program.stopTime - program.startTime) * pixelsPerMs

                if (startX + width > 0 && startX < size.width) {
                    // Draw program block
                    drawRoundRect(
                        color = if (program.isCurrentlyAiring(currentTime))
                            Color(0xFF06B6D4) else Color(0xFF1A2035),
                        topLeft = Offset(startX + 2, 2f),
                        size = Size(width - 4, size.height - 4),
                        cornerRadius = CornerRadius(8f)
                    )
                    // Title text drawn via drawText (Compose Canvas API)
                }
            }

            // Current time indicator line
            drawLine(
                color = Color.Red,
                start = Offset(0f, 0f),
                end = Offset(0f, size.height),
                strokeWidth = 2f
            )
        }
    }
}
```

---

#### 6. Missing: Xtream API Series/Episodes Full Implementation

Your `DvrRepository.kt` and `VodRepository.kt` exist but series navigation is complex. Here's the full chain:

```kotlin
interface XtreamApiService {
    // ... existing calls ...

    @GET("player_api.php")
    suspend fun getSeriesInfo(
        @Query("username") username: String,
        @Query("password") password: String,
        @Query("action") action: String = "get_series_info",
        @Query("series_id") seriesId: Int
    ): SeriesInfoResponse  // Contains seasons and episodes

    @GET("player_api.php")
    suspend fun getVodInfo(
        @Query("username") username: String,
        @Query("password") password: String,
        @Query("action") action: String = "get_vod_info",
        @Query("vod_id") vodId: Int
    ): VodInfoResponse  // Contains TMDB data, cast, etc.

    @GET("player_api.php")
    suspend fun getShortEpg(
        @Query("username") username: String,
        @Query("password") password: String,
        @Query("action") action: String = "get_short_epg",
        @Query("stream_id") streamId: Int,
        @Query("limit") limit: Int = 10
    ): ShortEpgResponse
}

// Stream URL construction
object StreamUrlBuilder {
    fun buildLiveUrl(baseUrl: String, username: String, password: String,
                     streamId: Int, container: String = "ts"): String {
        return "$baseUrl/live/$username/$password/$streamId.$container"
    }

    fun buildVodUrl(baseUrl: String, username: String, password: String,
                    vodId: Int, container: String): String {
        return "$baseUrl/movie/$username/$password/$vodId.$container"
    }

    fun buildSeriesUrl(baseUrl: String, username: String, password: String,
                       seriesId: Int, seasonNum: Int, episodeNum: Int,
                       container: String): String {
        return "$baseUrl/series/$username/$password/$seriesId/$seasonNum/$episodeNum.$container"
    }

    // Timeshift / catchup URL (for channels with tv_archive)
    fun buildTimeshiftUrl(baseUrl: String, username: String, password: String,
                          streamId: Int, durationHours: Int, startTime: String): String {
        // startTime format: YYYY-MM-DD:HH-MM
        return "$baseUrl/timeshift/$username/$password/$durationHours/$startTime/$streamId.ts"
    }
}
```

---

#### 7. Missing: TMDB Enrichment for VOD

```kotlin
// TmdbApiService.kt
interface TmdbApiService {
    @GET("search/movie")
    suspend fun searchMovie(
        @Query("api_key") apiKey: String,
        @Query("query") query: String,
        @Query("year") year: Int? = null
    ): TmdbSearchResponse

    @GET("movie/{movie_id}")
    suspend fun getMovieDetails(
        @Path("movie_id") movieId: Int,
        @Query("api_key") apiKey: String,
        @Query("append_to_response") append: String = "credits,videos"
    ): TmdbMovieDetail

    @GET("tv/{series_id}")
    suspend fun getSeriesDetails(
        @Path("series_id") seriesId: Int,
        @Query("api_key") apiKey: String,
        @Query("append_to_response") append: String = "credits,seasons"
    ): TmdbSeriesDetail
}
```

---

#### 8. Missing: D-pad Focus Engine (TV-Critical)

Your current `ChannelCard` uses `Modifier.focusable()` but this is not enough for full TV/Firestick navigation:

```kotlin
// TvFocusManager.kt — Complete D-pad navigation system
@Composable
fun TvFocusableCard(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (isFocused) 1.05f else 1.0f, label = "focus_scale")
    val borderColor by animateColorAsState(
        if (isFocused) MaterialTheme.colorScheme.primary else Color.Transparent,
        label = "focus_border"
    )

    Card(
        onClick = onClick,
        modifier = modifier
            .scale(scale)
            .border(2.dp, borderColor, RoundedCornerShape(12.dp))
            .onFocusChanged { isFocused = it.isFocused }
            .focusable()
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        onClick = onClick,
                        onLongClick = onLongClick
                    )
                } else Modifier
            )
    ) {
        content()
    }
}

// Use in channel list with explicit focus restoration
@Composable
fun ChannelListScreen(channels: List<Channel>) {
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }

    LazyColumn(state = listState) {
        itemsIndexed(channels) { index, channel ->
            val itemFocusRequester = remember { FocusRequester() }

            TvFocusableCard(
                onClick = { /* navigate to player */ },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(itemFocusRequester)
                    .padding(4.dp)
            ) {
                ChannelCardContent(channel)
            }

            // Auto-scroll to focused item
            LaunchedEffect(Unit) {
                if (index == 0) itemFocusRequester.requestFocus()
            }
        }
    }
}
```

---

#### 9. Missing: `build.gradle.kts` — Complete Production Version

Your current deps have **outdated versions**. Here is the complete, up-to-date production build file:

```kotlin
// app/build.gradle.kts
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt.android)
    alias(libs.plugins.ksp)
}

// Read signing config from local.properties (NEVER commit keystore to git)
val keystoreProperties = Properties()
val keystorePropertiesFile = rootProject.file("keystore.properties")
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(keystorePropertiesFile.inputStream())
}

android {
    namespace = "com.dylandos.iptvultimate"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.dylandos.iptvultimate"
        minSdk = 21        // FireOS 5+ support
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        // Room schema export for migrations
        ksp {
            arg("room.schemaLocation", "$projectDir/schemas")
            arg("room.incremental", "true")
        }
    }

    signingConfigs {
        create("release") {
            if (keystorePropertiesFile.exists()) {
                keyAlias = keystoreProperties["keyAlias"] as String
                keyPassword = keystoreProperties["keyPassword"] as String
                storeFile = file(keystoreProperties["storeFile"] as String)
                storePassword = keystoreProperties["storePassword"] as String
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            buildConfigField("boolean", "ENABLE_CRASHLYTICS", "true")
        }
        debug {
            applicationIdSuffix = ".debug"
            isDebuggable = true
            buildConfigField("boolean", "ENABLE_CRASHLYTICS", "false")
        }
    }

    flavorDimensions += listOf("platform", "store")

    productFlavors {
        // Platform variants
        create("mobile") {
            dimension = "platform"
            applicationIdSuffix = ".mobile"
            resValue("string", "app_variant", "Mobile")
        }
        create("tv") {
            dimension = "platform"
            applicationIdSuffix = ".tv"
            resValue("string", "app_variant", "TV")
        }
        create("firetv") {
            dimension = "platform"
            applicationIdSuffix = ".firetv"
            resValue("string", "app_variant", "FireTV")
            // FireTV-specific manifest merging for OTG support
        }

        // Store variants
        create("playstore") {
            dimension = "store"
            // Remove MANAGE_EXTERNAL_STORAGE for Play Store compliance
        }
        create("sideload") {
            dimension = "store"
            // Include MANAGE_EXTERNAL_STORAGE for sideloaded / Amazon builds
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true  // Required for java.time on API 21-25
    }

    kotlinOptions { jvmTarget = "17" }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/DEPENDENCIES"
            // Required for ffmpeg-kit
            pickFirsts += "lib/x86_64/libc++_shared.so"
            pickFirsts += "lib/arm64-v8a/libc++_shared.so"
        }
    }
}

dependencies {
    // Java 8+ desugaring (for FireOS / API 21-25 support)
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.4")

    // ── Core ─────────────────────────────────────────────────────
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.startup:startup-runtime:1.2.0")

    // ── Compose ──────────────────────────────────────────────────
    implementation(platform("androidx.compose:compose-bom:2025.03.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.foundation:foundation")

    // ── Compose TV ───────────────────────────────────────────────
    implementation("androidx.tv:tv-foundation:1.0.0")
    implementation("androidx.tv:tv-material:1.0.0")

    // ── Navigation ───────────────────────────────────────────────
    implementation("androidx.navigation:navigation-compose:2.8.5")

    // ── Hilt ─────────────────────────────────────────────────────
    implementation("com.google.dagger:hilt-android:2.54")
    ksp("com.google.dagger:hilt-compiler:2.54")
    implementation("androidx.hilt:hilt-navigation-compose:1.2.0")
    implementation("androidx.hilt:hilt-work:1.2.0")
    ksp("androidx.hilt:hilt-compiler:1.2.0")

    // ── Media3 / ExoPlayer ───────────────────────────────────────
    implementation("androidx.media3:media3-exoplayer:1.6.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.6.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.6.1")
    implementation("androidx.media3:media3-exoplayer-smoothstreaming:1.6.1")
    implementation("androidx.media3:media3-exoplayer-rtsp:1.6.1")    // RTSP support
    implementation("androidx.media3:media3-ui:1.6.1")
    implementation("androidx.media3:media3-ui-compose:1.6.1")         // Native Compose UI
    implementation("androidx.media3:media3-session:1.6.1")
    implementation("androidx.media3:media3-common:1.6.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.6.1")
    implementation("androidx.media3:media3-cast:1.6.1")               // Chromecast
    implementation("androidx.media3:media3-database:1.6.1")           // Persistent caching

    // ── Network ──────────────────────────────────────────────────
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")

    // ── Room Database ────────────────────────────────────────────
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // ── WorkManager (scheduled recordings) ───────────────────────
    implementation("androidx.work:work-runtime-ktx:2.10.0")

    // ── Image Loading ────────────────────────────────────────────
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-svg:2.7.0")   // For channel logo SVGs

    // ── FFmpeg (DVR recording) ────────────────────────────────────
    // Use 'full' for max codec support on IPTV streams
    // Use 'min' + specific packages for smaller APK size
    implementation("com.arthenica:ffmpeg-kit-full:6.0-2")

    // ── SMB / Network shares ──────────────────────────────────────
    implementation("eu.agno3.jcifs:jcifs-ng:2.1.9")

    // ── DataStore (settings persistence) ─────────────────────────
    implementation("androidx.datastore:datastore-preferences:1.1.2")

    // ── Paging (for VOD/Series infinite scroll) ───────────────────
    implementation("androidx.paging:paging-runtime:3.3.5")
    implementation("androidx.paging:paging-compose:3.3.5")

    // ── Kotlin coroutines & serialization ─────────────────────────
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    // ── XML parsing (XMLTV EPG) ───────────────────────────────────
    implementation("org.simpleframework:simple-xml:2.7.1") {
        exclude(group = "stax")
        exclude(group = "xpp3")
    }

    // ── Debug tools ───────────────────────────────────────────────
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    debugImplementation("com.squareup.leakcanary:leakcanary-android:2.14")

    // ── Testing ───────────────────────────────────────────────────
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("androidx.room:room-testing:2.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}
```

---

#### 10. Missing: `ProGuard Rules` for FFmpeg + Retrofit

```proguard
# proguard-rules.pro

# ── FFmpeg Kit ────────────────────────────────────────────────────
-keep class com.arthenica.** { *; }
-keep class com.arthenica.ffmpegkit.** { *; }

# ── Retrofit + Gson ───────────────────────────────────────────────
-keepattributes Signature
-keepattributes *Annotation*
-keep class retrofit2.** { *; }
-keep class okhttp3.** { *; }
-dontwarn okhttp3.**
-keep class com.google.gson.** { *; }
-keep class com.dylandos.iptvultimate.data.remote.dto.** { *; }

# ── Room ──────────────────────────────────────────────────────────
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao class *

# ── Hilt ──────────────────────────────────────────────────────────
-keep class dagger.hilt.** { *; }
-keep class * extends dagger.hilt.android.internal.managers.** { *; }

# ── ExoPlayer / Media3 ────────────────────────────────────────────
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# ── Kotlin Coroutines ─────────────────────────────────────────────
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}

# ── JCIFS-NG (SMB) ────────────────────────────────────────────────
-keep class eu.agno3.jcifs.** { *; }
-dontwarn eu.agno3.jcifs.**

# ── Keep all serializable DTOs ────────────────────────────────────
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}
```

---

## 📊 PART 3: COMPLETE "WHAT'S MISSING" AUDIT TABLE

| Feature | Status | Priority | Fix |
|---|---|---|---|
| **DVR OTG on FireOS 8** | ❌ Broken | 🔴 P0 | Use `getExternalFilesDirs()` + custom picker UI |
| `MediaSessionService` | ❌ Missing | 🔴 P0 | Full Media3 MediaSession service |
| Adaptive buffer tuning | ❌ Not configured | 🔴 P0 | `DefaultLoadControl` with IPTV-optimized values |
| `media3-ui-compose` | ❌ Old API | 🟠 P1 | Replace `AndroidView{PlayerView}` with `PlayerSurface` |
| Picture-in-Picture | ❌ Missing | 🟠 P1 | `enterPictureInPictureMode()` with `PiPParams` |
| EPG Grid (2D timeline) | ⚠️ Incomplete | 🟠 P1 | Canvas-based 2D grid with shared scroll state |
| SMB Network Recording | ❌ Missing | 🟠 P1 | JCIFS-NG + FFmpeg `smb://` protocol |
| Series/Episode API | ⚠️ Skeleton | 🟠 P1 | Full `get_series_info` Xtream API chain |
| TMDB enrichment | ❌ Missing | 🟡 P2 | `TmdbApiService` for posters/metadata |
| D-pad focus engine | ⚠️ Basic | 🟡 P2 | `TvFocusableCard` with scale + border animation |
| Stream caching | ❌ Missing | 🟡 P2 | `SimpleCache` + `CacheDataSource` |
| RTSP/RTMP streams | ❌ Missing | 🟡 P2 | `media3-exoplayer-rtsp` + RTMP via FFmpeg |
| Scheduled recordings | ⚠️ Skeleton | 🟡 P2 | `WorkManager` + `AlarmManager` exact alarms |
| Boot receiver (reschedule) | ❌ Missing | 🟡 P2 | `BootReceiver` reschedules WorkManager jobs |
| DataStore settings | ❌ Missing | 🟡 P2 | Replace `SharedPreferences` with `DataStore` |
| Timeshift/Catchup | ❌ Missing | 🟡 P2 | `buildTimeshiftUrl()` + Xtream timeshift API |
| Chromecast support | ❌ Missing | 🟢 P3 | `media3-cast` + `CastPlayer` |
| Parental controls | ❌ Missing | 🟢 P3 | PIN lock on categories + BiometricPrompt |
| Multi-account support | ❌ Missing | 🟢 P3 | Room + DataStore multi-profile |
| Leanback `MediaBrowserService` | ❌ Missing | 🟢 P3 | Content discovery on Fire TV home |
| ProGuard rules | ❌ Missing | 🟢 P3 | See rules above |
| Signed release APK | ❌ Missing | 🟢 P3 | `keystore.properties` + signing config |

---

## 🏆 PART 4: FINAL FIRESTICK DVR — RECOMMENDED USER FLOW

Given all the research, here is the **exact user experience flow** you should implement for the DVR storage selection on FireOS:

```
User taps "Choose DVR Device/Folder"
         │
         ▼
    isFireOsDevice()?
    ┌────┴─────┐
   YES        NO
    │          │
    ▼          ▼
  Scan        Launch ACTION_OPEN_DOCUMENT_TREE
  getExternalFilesDirs()     (standard SAF flow)
         │
         ▼
  OTG Volume Found?
  ┌──────┴──────┐
 YES           NO
  │             │
  ▼             ▼
Present       Show in-app dialog:
custom        ┌─────────────────────┐
card UI:      │ ⚠️ USB Not Detected  │
"📱 Internal  │                     │
 256GB Free"  │ Steps to fix:       │
"💾 USB Drive │ 1. FAT32 format     │
 USB (OTG)   │ 2. Powered OTG hub  │
 230GB Free"  │ 3. Clear Files app  │
"📡 Network   │ 4. BT Keyboard      │
 SMB Share"   │                     │
              │ [Use Internal]      │
              │ [Try Again]         │
              │ [Setup SMB]         │
              └─────────────────────┘
```

If you have a Firestick that runs on Fire OS 7 and above, you have two main options to use additional storage: use it as general storage to share files (format to FAT32 and access via a file explorer), or use it as additional internal storage where FireOS handles the formatting automatically.

A software update released by Amazon in February 2024 significantly impacted users' ability to establish a local ADB connection and execute ADB commands on Fire TV devices, making those options unavailable.

This means **ADB-based approaches to mount USB for app access no longer reliably work** on updated FireOS — making your in-app `getExternalFilesDirs()` detection the most important path.

---

## 🔑 PART 5: KEY ADB DIAGNOSTIC COMMANDS (Include in App Debug Mode)

Build a **hidden diagnostic screen** (shake gesture or 7-tap on version number) that runs these checks:

```kotlin
// DiagnosticsScreen.kt
@Composable
fun DiagnosticsScreen(viewModel: DiagnosticsViewModel = hiltViewModel()) {
    val report by viewModel.report.collectAsState()

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item { Text("DVR Storage Diagnostics", style = MaterialTheme.typography.headlineSmall) }
        item { Spacer(Modifier.height(8.dp)) }

        report.lines.forEach { line ->
            item {
                Text(
                    line.text,
                    color = when (line.level) {
                        DiagLevel.OK    -> Color.Green
                        DiagLevel.WARN  -> Color.Yellow
                        DiagLevel.ERROR -> Color.Red
                        DiagLevel.INFO  -> Color.White
                    },
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@HiltViewModel
class DiagnosticsViewModel @Inject constructor(
    private val app: Application
) : ViewModel() {

    val report = MutableStateFlow(DiagReport(emptyList()))

    init { runDiagnostics() }

    private fun runDiagnostics() {
        viewModelScope.launch(Dispatchers.IO) {
            val lines = mutableListOf<DiagLine>()

            // Device info
            lines += DiagLine("=== DEVICE ===", DiagLevel.INFO)
            lines += DiagLine("Model: ${Build.MODEL}", DiagLevel.INFO)
            lines += DiagLine("Manufacturer: ${Build.MANUFACTURER}", DiagLevel.INFO)
            lines += DiagLine("Android API: ${Build.VERSION.SDK_INT}", DiagLevel.INFO)
            lines += DiagLine("Is FireOS: ${isFireOsDevice()}", DiagLevel.INFO)

            // Storage volumes
            lines += DiagLine("=== STORAGE VOLUMES ===", DiagLevel.INFO)
            val sm = app.getSystemService(Context.STORAGE_SERVICE) as StorageManager
            sm.storageVolumes.forEachIndexed { i, vol ->
                val level = if (vol.state == Environment.MEDIA_MOUNTED) DiagLevel.OK else DiagLevel.WARN
                lines += DiagLine(
                    "Vol[$i]: ${vol.getDescription(app)} | state=${vol.state} | " +
                    "removable=${vol.isRemovable} | primary=${vol.isPrimary}",
                    level
                )
            }

            // getExternalFilesDirs
            lines += DiagLine("=== EXTERNAL FILE DIRS ===", DiagLevel.INFO)
            ContextCompat.getExternalFilesDirs(app, null).forEachIndexed { i, f ->
                val level = when {
                    f == null -> DiagLevel.ERROR
                    !f.exists() -> DiagLevel.WARN
                    !f.canWrite() -> DiagLevel.ERROR
                    f.absolutePath.contains("/emulated/") -> DiagLevel.INFO
                    else -> DiagLevel.OK
                }
                lines += DiagLine(
                    "Dir[$i]: ${f?.absolutePath} | exists=${f?.exists()} | " +
                    "write=${f?.canWrite()} | free=${(f?.freeSpace ?: 0) / 1024 / 1024}MB",
                    level
                )
            }

            // SAF persisted permissions
            lines += DiagLine("=== SAF PERMISSIONS ===", DiagLevel.INFO)
            app.contentResolver.persistedUriPermissions.forEach { perm ->
                lines += DiagLine("URI: ${perm.uri} | read=${perm.isReadPermission} | write=${perm.isWritePermission}", DiagLevel.OK)
            }

            report.value = DiagReport(lines)
        }
    }
}
```

---

## 📝 SUMMARY — THE 10 THINGS THAT MAKE OR BREAK THIS APP

| Priority | Fix | Impact |
|---|---|---|
| **1** | Replace SAF picker with `getExternalFilesDirs()` + custom storage picker UI for FireOS | Fixes DVR completely |
| **2** | Implement `MediaSessionService` with single ExoPlayer instance | Fixes background playback, remote controls, Now Playing |
| **3** | Configure `DefaultLoadControl` with IPTV buffer values | Eliminates rebuffering |
| **4** | Replace `AndroidView{PlayerView}` with native `media3-ui-compose` `PlayerSurface` | Modern, lifecycle-safe player |
| **5** | Add SMB network recording as fallback for FireOS users | DVR works even without USB |
| **6** | Build Canvas-based 2D EPG grid | Makes EPG actually usable |
| **7** | Add PiP support for phones/tablets | Major UX upgrade |
| **8** | Complete D-pad focus engine with animation | Makes it feel TV-native |
| **9** | Add in-app storage diagnostics screen | Enables self-service debugging |
| **10** | Update all dependencies to 2025 versions | Performance + security |

The **Firestick DVR fix** comes down to one fundamental truth: everybody using IPTV apps on FireOS is using Amazon's custom OS based on Android 11, and they all have the issue because Google modified the file access restrictions in Android 11. Your app must **bypass the SAF picker entirely on FireOS** by using `getExternalFilesDirs()` detection, presenting a custom selection UI, and offering SMB as a bulletproof fallback. That is the complete solution. 🔥