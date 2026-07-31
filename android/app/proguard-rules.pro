# DYLANDOS IPTV ULTIMATE - ProGuard Rules

# ── Keep AndroidX & Material3 ──────────────────────────────────────
-keep class androidx.** { *; }
-keep interface androidx.** { *; }
-dontwarn androidx.**

# ── Keep Compose Runtime ───────────────────────────────────────────
-keep class androidx.compose.** { *; }
-keep interface androidx.compose.** { *; }
-dontwarn androidx.compose.**

# ── Keep Kotlin Metadata ───────────────────────────────────────────
-keep class kotlin.** { *; }
-keep class kotlin.Metadata { *; }
-keepattributes *Annotation*

# ── Keep Retrofit & OkHttp ─────────────────────────────────────────
-keepattributes Signature
-keepattributes Exceptions
-keep class retrofit2.** { *; }
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-dontwarn retrofit2.**
-dontwarn okhttp3.**

# ── Keep Gson ──────────────────────────────────────────────────────
-keep class com.google.gson.** { *; }
-keep class * implements com.google.gson.TypeAdapter
-keep class * implements com.google.gson.TypeAdapterFactory
-keep class * implements com.google.gson.JsonSerializer
-keep class * implements com.google.gson.JsonDeserializer

# ── Keep Room Database ─────────────────────────────────────────────
-keep class androidx.room.** { *; }
-keep @androidx.room.Entity class *
-dontwarn androidx.room.**

# ── Keep Hilt ──────────────────────────────────────────────────────
-keep class dagger.** { *; }
-keep class javax.inject.** { *; }
-keep class * extends dagger.hilt.android.lifecycle.HiltViewModel
-keep @dagger.hilt.android.lifecycle.HiltViewModel class * { *; }

# ── Keep Media3/ExoPlayer ──────────────────────────────────────────
-keep class androidx.media3.** { *; }
-keep interface androidx.media3.** { *; }
-dontwarn androidx.media3.**

# ── Keep Application Models ────────────────────────────────────────
-keep class com.dylandos.iptv.ultimate.data.model.** { *; }
-keep class com.dylandos.iptv.ultimate.data.db.entity.** { *; }

# ── Keep Parcelable ────────────────────────────────────────────────
-keep class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator *;
}

# ── Keep Serializable ──────────────────────────────────────────────
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# ── Remove Logging in Release ──────────────────────────────────────
-assumenosideeffects class android.util.Log {
    public static *** d(...);
    public static *** v(...);
    public static *** i(...);
}

-assumenosideeffects class timber.log.Timber {
    public static *** d(...);
    public static *** v(...);
    public static *** i(...);
}

# ── Keep LibVLC (JNI bridge — native C calls Java by exact name at runtime) ───
# Without these rules R8 renames/removes the JNI entry points and the app
# crashes immediately when any channel or movie is selected.
-keep class org.videolan.libvlc.** { *; }
-keep interface org.videolan.libvlc.** { *; }
-dontwarn org.videolan.libvlc.**

# ── Keep MPV JNI bindings (libmpv / libplayer) ──────────────────────────────
-keep class is.xyz.mpv.** { *; }
-keepclassmembers class is.xyz.mpv.MPVLib { *; }
-keep class is.xyz.mpv.MPVLib$* { *; }
-dontwarn is.xyz.mpv.**

# ── Keep Coil 2.x Image Loader ─────────────────────────────────────────────
# Coil uses ServiceLoader to discover Fetcher, Decoder, and Mapper factories
# at runtime. R8 shrinking removes/renames these classes, causing 100% image
# load failures in release builds (ServiceLoader returns empty iterator).
-keep class io.coil.kt.** { *; }
-keep interface io.coil.kt.** { *; }
-dontwarn io.coil.kt.**
-keep class coil.** { *; }
-keep interface coil.** { *; }
-dontwarn coil.**
# ServiceLoader: keep all META-INF/services entries for Coil component factories
-keepnames class coil.decode.* { *; }
-keepnames class coil.fetch.* { *; }
-keepnames class coil.intercept.* { *; }
-keepnames class coil.map.* { *; }
# Kotlin coroutines used by Coil internally
-keep class kotlinx.coroutines.android.** { *; }
-dontwarn kotlinx.coroutines.**
