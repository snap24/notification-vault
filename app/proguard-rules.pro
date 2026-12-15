# Keep class/method names readable for F-Droid & open-source crash reports while still
# running full R8 dead-code shrinking, optimization, and resource shrinking.
-dontobfuscate

# SQLCipher native JNI callbacks & database wrapper classes
-keep class net.zetetic.** { *; }
-dontwarn net.zetetic.**

# Room database & generated _Impl classes / DAOs / FTS entities
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }
-keep class com.zygisk_enc.notivault.database.** { *; }

# WorkManager workers instantiated via reflection
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Custom Views inflated from XML layouts
-keepclassmembers class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}
-keep class com.zygisk_enc.notivault.view.** { *; }

# ViewModel & AndroidX Lifecycle constructors
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}
-keepclassmembers class * extends androidx.lifecycle.AndroidViewModel {
    <init>(...);
}

# App Widgets, Services, Receivers & Activities
-keep class com.zygisk_enc.notivault.widget.** { *; }
-keep class com.zygisk_enc.notivault.service.** { *; }
