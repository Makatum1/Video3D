# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Mantener métodos expuestos al WebView mediante @JavascriptInterface.
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Mantener información de línea para stack traces de depuración.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Evitar problemas con clases de Room/SQLite y atributos de anotaciones.
-keepattributes *Annotation*
-keep class * extends androidx.room.RoomDatabase { *; }

# MapLibre GL Native
-keep class org.maplibre.android.** { *; }
-dontwarn org.maplibre.android.**

