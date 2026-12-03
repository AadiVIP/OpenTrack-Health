# Keep Health Connect reflection-free but preserve record serializers.
-keep class androidx.health.connect.client.records.** { *; }
-keep class androidx.health.connect.client.request.** { *; }
-keep class androidx.health.connect.client.response.** { *; }
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**
