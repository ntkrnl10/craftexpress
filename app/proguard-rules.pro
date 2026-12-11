# Production R8 rules for CraftExpress (local-first offline photo editor).

# Keep Liquid Glass AGSL backdrop shaders & classes
-keep class com.kyant.backdrop.** { *; }
-dontwarn com.kyant.backdrop.**

# Keep LiteRT / TensorFlow Lite JNI hooks and GPU delegates
-keep class com.google.ai.edge.litert.** { *; }
-keep class org.tensorflow.lite.** { *; }
-dontwarn com.google.ai.edge.litert.**
-dontwarn org.tensorflow.lite.**

# Keep MediaPipe Tasks Vision JNI & native packet/graph bindings
-keep class com.google.mediapipe.** { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { *; }
-dontwarn com.google.mediapipe.**

# Keep FileProvider & external intent activity entry points
-keep class androidx.core.content.FileProvider { *; }
-keep class com.craftexpress.app.MainActivity { *; }

# Keep ExifInterface & persisted JSON/settings/library/draft/DNG metadata DTOs & enums
-keep class androidx.exifinterface.media.ExifInterface { *; }
-keepclassmembers enum com.craftexpress.app.ui.theme.AppThemeMode { *; }
-keepclassmembers enum com.craftexpress.app.data.PhotoSortOrder { *; }
-keepclassmembers enum com.craftexpress.app.data.PhotoFilter { *; }
-keepclassmembers enum com.craftexpress.app.editing.export.** { *; }
-keepclassmembers enum com.craftexpress.app.editing.color.** { *; }
-keep class com.craftexpress.app.data.SimpleJson { *; }
-keep class com.craftexpress.app.data.model.** { *; }
-keep class com.craftexpress.app.ui.theme.ThemeSettings { *; }
-keep class com.craftexpress.app.editing.model.** { *; }
-keep class com.craftexpress.app.editing.persistence.** { *; }
-keep class com.craftexpress.app.editing.presets.PhotoPreset { *; }
-keep class com.craftexpress.app.editing.export.LinearDngMetadata { *; }
-keep class com.craftexpress.app.editing.export.LinearDngHeader { *; }
-keep class com.craftexpress.app.editing.export.ExportSettings { *; }

# Strip verbose and debug logging in release builds
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
}

# Keep Kotlin Coroutines debug/service loader & suppress optional annotations warnings
-dontwarn kotlinx.coroutines.debug.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.jspecify.annotations.**
