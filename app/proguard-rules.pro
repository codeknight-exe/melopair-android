# ==============================================================================
# MeloPair Android ProGuard & R8 Configuration
# ==============================================================================

# Stack trace preservation & de-obfuscation support
-renamesourcefileattribute SourceFile
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, SourceFile, LineNumberTable

# 1. Android Manifest Components (Activities, Services, Receivers, Providers)
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Application
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.content.ContentProvider
-keep public class com.melopair.app.service.MeloPairPlaybackService { *; }

# 2. Gson & Model Serialization (Keep fields with @SerializedName and all model entities)
-keepclassmembers,allowobfuscation class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keep class com.google.gson.** { *; }
-keep class com.melopair.app.model.** { *; }
-keepclassmembers class com.melopair.app.model.** { *; }
-keep class com.melopair.app.sponsorblock.SkipSegment { *; }
-keep class com.melopair.app.rooms.RoomSyncState { *; }
-keep class com.melopair.app.auth.AuthUser { *; }
-keep class com.melopair.app.db.** { *; }

# 3. NewPipeExtractor & Rhino JS Engine
-keep class org.schabi.newpipe.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.schabi.newpipe.**

# 4. Media3 / ExoPlayer / MediaSession
-keep class androidx.media3.** { *; }
-keep class androidx.media.** { *; }
-dontwarn androidx.media3.**

# 5. Security & EncryptedSharedPreferences
-keep class androidx.security.crypto.** { *; }
-dontwarn androidx.security.crypto.**

# 6. Firebase & Google Credential Manager
-keep class com.google.firebase.** { *; }
-keep class androidx.credentials.** { *; }
-dontwarn com.google.firebase.**
-dontwarn androidx.credentials.**

# 7. OkHttp, Okio, Coroutines
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-keep class kotlinx.coroutines.** { *; }

# 8. ONNX Runtime Mobile (Preserve JNI callbacks & tensor classes)
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# 9. Strip verbose/debug logs in release builds to maximize speed and shrink code
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
}

# 10. WorkManager, Room & App Startup (preserve reflective Database_Impl constructors)
-keep class androidx.work.** { *; }
-keep class * extends androidx.room.RoomDatabase {
    public <init>();
}
-keep class androidx.room.** { *; }
-keep class androidx.startup.** { *; }
-dontwarn androidx.work.**
-dontwarn androidx.room.**
