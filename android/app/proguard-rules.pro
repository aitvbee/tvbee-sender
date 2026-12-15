# TVBee ProGuard / R8 rules
-dontwarn javax.annotation.**

# Umeng U-App & U-APM (required for reflection, crash capture & analytics)
-keep class com.umeng.** { *; }
-keep class com.uc.** { *; }
-keep class com.efs.** { *; }
-keep class org.repackage.** { *; }
-keep class com.uyumao.** { *; }
-keepclassmembers class * {
    public <init>(org.json.JSONObject);
}
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keep public class app.tvbee.R$*{
    public static final int *;
}
-dontwarn com.umeng.**
-dontwarn com.uc.**
-dontwarn com.efs.**
-dontwarn com.uyumao.**
-dontwarn org.repackage.**

# Preserve source file & line numbers for U-APM crash stack symbolication
-keepattributes SourceFile,LineNumberTable
