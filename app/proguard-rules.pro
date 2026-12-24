# Keep data models used for JSON serialization
-keep class com.example.myapplication.UserSession { *; }
-keep class com.example.myapplication.UserProfile { *; }
-keep class com.example.myapplication.GameStats { *; }
-keep class com.example.myapplication.UserAccountData { *; }

# Keep OkHttp & Coil
-dontwarn okhttp3.**
-dontwarn okio.**
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
