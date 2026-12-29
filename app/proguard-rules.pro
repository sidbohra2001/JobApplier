-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# App models & Gson serialization
-keep class com.jobapplier.core.model.** { *; }
-keep class com.jobapplier.core.network.GeminiClient$GeminiMatchOutput { *; }
-keep class com.jobapplier.core.data.JsonProfileCodec { *; }
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keep class com.google.gson.** { *; }
-dontwarn com.google.gson.**

# WorkManager & foreground overlay service (instantiated by reflection)
-keep class com.jobapplier.AutoSyncWorker { *; }
-keep class com.jobapplier.FloatingQuickFillService { *; }

# Room database & entities
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.**

# pdfbox-android (on-device PDF resume extraction)
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-dontwarn com.tom_roush.pdfbox.**
-dontwarn com.tom_roush.fontbox.**
-dontwarn org.bouncycastle.**
-dontwarn javax.imageio.**
-dontwarn java.awt.**
