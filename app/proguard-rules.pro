# Keep line numbers for crash diagnostics
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Keep OSP protocol & Moshi @JsonClass models for safe serialization under R8
-keep @com.squareup.moshi.JsonClass class com.example.** { *; }
-keepclassmembers @com.squareup.moshi.JsonClass class com.example.** { *; }
-keep class com.example.core.protocol.** { *; }
-keep class com.example.core.transport.** { *; }
-keep class com.example.core.bridge.** { *; }
-keep class com.example.core.edgedrop.** { *; }
-keep class com.example.core.tapconnect.** { *; }

# Keep Kotlin reflection metadata used by Moshi KotlinJsonAdapterFactory
-keep class kotlin.Metadata { *; }
-keepclassmembers class * {
    @com.squareup.moshi.Json <fields>;
}

# Keep Room entities & DAOs
-keep class com.example.data.local.** { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-dontwarn androidx.room.**

# Keep AndroidX FileProvider
-keep class androidx.core.content.FileProvider { *; }
