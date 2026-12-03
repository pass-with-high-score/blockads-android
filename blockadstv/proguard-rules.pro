# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# Room resolves the generated *_Impl database class by name (Class.forName), so
# it must keep both its name and its members.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class app.pwhs.blockadstv.data.TvDatabase_Impl { *; }
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao interface *

# Lets R8 widen access where needed so it can inline across classes.
-allowaccessmodification

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile