# ---- OkHttp ----
# OkHttp ships with optional platform support that R8 cannot fully see.
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# ---- Gson ----
# DTOs are deserialized reflectively and field names are referenced by
# @SerializedName, so keep every model class and its members.
-keep class com.tempmail.app.data.model.** { *; }
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes InnerClasses,EnclosingMethod
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations
-keepclassmembers,allowobfuscation class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keep,allowobfuscation,allowshrinking class com.google.gson.reflect.TypeToken
-keep,allowobfuscation,allowshrinking class * extends com.google.gson.reflect.TypeToken
-dontwarn sun.misc.**

# ---- Kotlin ----
-dontwarn kotlin.**
-keepclassmembers class kotlin.Metadata { public <methods>; }

# ---- App entry points ----
-keep class com.tempmail.app.TempMailApp { *; }
-keep class com.tempmail.app.MainActivity { *; }

# ---- WebView JS bridge (none currently, but keep if added later) ----
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
