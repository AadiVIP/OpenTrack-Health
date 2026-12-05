# R8 configuration for the OpenTrack Health release build.
#
# The rules are grouped by the library that needs them. Each group exists because that library
# resolves something by name at runtime — a Room DAO implementation, a Hilt factory, a Health
# Connect record's Parcelable CREATOR, an osmdroid tile provider — and R8 cannot see the
# reference statically. Removing a group does not fail the build; it fails on the device, which
# is exactly the kind of bug that must not reach a release.

# ---------------------------------------------------------------- attributes & metadata
# Keep the generic signatures and annotations that libraries read reflectively (Room reads
# @Entity/@Query annotations, Hilt reads @Inject, kotlinx.serialization reads @Serializable).
-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes *Annotation*,AnnotationDefault
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations
-keepattributes RuntimeVisibleTypeAnnotations,AnnotationDefault
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Do not strip the Kotlin metadata: kotlin-reflect and kotlinx.serialization both read it.
-keep class kotlin.Metadata { *; }
-dontwarn kotlin.**
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }

# ---------------------------------------------------------------- app entry points
# Activities, services, receivers and providers are instantiated by the framework from the
# manifest. Their names must survive renaming.
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.content.ContentProvider
-keep public class * extends android.app.Application
-keep public class * extends android.app.backup.BackupAgentHelper
-keep public class * extends androidx.work.ListenableWorker
-keep public class * extends android.appwidget.AppWidgetProvider

# Compose's tooling and preview annotations are only needed in debug.
-dontwarn androidx.compose.**

# ---------------------------------------------------------------- Hilt / Dagger
# Hilt generates and looks up factories by name; the generated names are part of the contract.
-keep class dagger.hilt.** { *; }
-keep class javax.inject.** { *; }
-keep class * extends dagger.hilt.android.internal.managers.ViewComponentManager$FragmentContextWrapper
-keep,allowobfuscation @interface dagger.hilt.android.lifecycle.HiltViewModel
-keep @dagger.hilt.android.HiltAndroidApp class * { *; }
-keep @dagger.hilt.android.AndroidEntryPoint class * { *; }
-keep @dagger.hilt.android.lifecycle.HiltViewModel class * { *; }
-keepclassmembers class * extends dagger.hilt.android.internal.managers.ViewComponentManager$FragmentContextWrapper {
    <init>(...);
}
# Hilt's generated component is loaded reflectively from the application class name.
-keepnames class * extends dagger.hilt.internal.GeneratedComponent
-keepnames class * extends dagger.hilt.internal.GeneratedComponentManager
-dontwarn dagger.hilt.**

# ---------------------------------------------------------------- Room
# Room generates `<Entity>_Impl`, `*Dao_Impl` and the database implementation, all resolved by
# name from the generated `AppDatabase_Impl`.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class androidx.room.RoomDatabase { *; }
-keep class androidx.room.Room { *; }
-keep class androidx.sqlite.db.** { *; }
-keep class androidx.room.util.** { *; }
-keepclassmembers class * extends androidx.room.RoomDatabase {
    <init>(...);
    public ** getOpenHelper();
}
-keepclassmembers @androidx.room.Entity class * {
    <init>(...);
    <fields>;
}
# Room reads the generic type argument of DAO return types through these signatures.
-keepclassmembers class * {
    @androidx.room.* <methods>;
}
-dontwarn androidx.room.paging.**

# ---------------------------------------------------------------- Health Connect
# Every record is Parcelable and is (de)serialised inside the provider process by class name.
# Losing a CREATOR or a field accessor makes the whole sync throw at runtime.
-keep class androidx.health.connect.client.records.** { *; }
-keep class androidx.health.connect.client.request.** { *; }
-keep class androidx.health.connect.client.response.** { *; }
-keep class androidx.health.connect.client.aggregate.** { *; }
-keep class androidx.health.connect.client.permission.** { *; }
-keep class androidx.health.connect.client.time.** { *; }
-keep class androidx.health.connect.client.units.** { *; }
-keep class androidx.health.platform.client.** { *; }
-keepclassmembers class androidx.health.connect.client.records.** {
    public static final ** CREATOR;
    <fields>;
}
-keepclassmembers,allowobfuscation class * implements android.os.Parcelable {
    public static final ** CREATOR;
}
-dontwarn androidx.health.connect.client.**

# ---------------------------------------------------------------- osmdroid
# osmdroid instantiates tile providers and overlay classes from configuration strings, and its
# native tile cache is reached through JNI.
#
# The blanket keep is what protects the offline tile path specifically: SqlTileWriter opens its
# SQLite database reflectively and TileSourceFactory resolves tile sources by name, so R8 stripping
# any of those classes would leave the map blank at runtime while the release build stayed green.
# The whole package is kept rather than the handful of classes used today, because a new tile
# source or overlay is a runtime lookup that R8 cannot see.
-keep class org.osmdroid.** { *; }
-keep class org.metalev.multitouch.** { *; }
-keepclassmembers class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**
-dontwarn org.metalev.**

# ---------------------------------------------------------------- kotlinx.serialization
# The plugin generates `$serializer` companions and resolves them reflectively.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.opentrack.health.**$$serializer { *; }
-keepclassmembers class com.opentrack.health.** {
    *** Companion;
}
-keepclasseswithmembers class com.opentrack.health.** {
    kotlinx.serialization.KSerializer serializer(...);
}
# The AppSettings blob is the one serialised type whose class name appears in stored JSON.
-keep class com.opentrack.health.domain.model.** { *; }

# ---------------------------------------------------------------- Gson (if pulled transitively)
-keep class com.google.gson.** { *; }
-keep class * implements com.google.gson.TypeAdapterFactory
-keep class * implements com.google.gson.JsonSerializer
-keep class * implements com.google.gson.JsonDeserializer
-dontwarn com.google.gson.**

# ---------------------------------------------------------------- Glance widget
# Glance resolves composable receivers and the GlanceAppWidget receiver from the manifest.
-keep class androidx.glance.** { *; }
-keep class * extends androidx.glance.appwidget.GlanceAppWidgetReceiver { *; }
-keep class * extends androidx.glance.appwidget.GlanceAppWidget { *; }
-dontwarn androidx.glance.**

# ---------------------------------------------------------------- WorkManager
# Workers are constructed by name through the WorkerFactory.
-keep class * extends androidx.work.ListenableWorker { *; }
-keep class * extends androidx.work.CoroutineWorker { *; }
-keep class androidx.work.** { *; }
-dontwarn androidx.work.**

# ---------------------------------------------------------------- DataStore / protobuf
-dontwarn androidx.datastore.**
-keep class androidx.datastore.** { *; }

# ---------------------------------------------------------------- Play services location
# Only the location APIs are used; the rest of the Play services surface is absent on purpose.
-keep class com.google.android.gms.location.** { *; }
-dontwarn com.google.android.gms.**

# ---------------------------------------------------------------- misc
# Enum valueOf/values are used by the settings serialiser and the catalogue.
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
# Keep native method names intact.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
# Compose runtime keeps its own bookkeeping; silencing the false positives.
-dontwarn org.jetbrains.annotations.**
-dontwarn javax.annotation.**
-dontwarn kotlinx.coroutines.debug.**
