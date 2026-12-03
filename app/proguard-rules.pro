# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Keep line number info for debugging crashes
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Room resolves the generated *_Impl database class by name (Class.forName), so
# it must keep both its name and its members. The explicit rule for our database
# is what makes that guarantee obvious when reading this file.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class app.pwhs.blockads.data.AppDatabase_Impl { *; }
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao interface *

# Go tunnel (gomobile): JNI looks these classes and members up by name.
-keep class tunnel.** { *; }

# Ktor, Koin, Sentry, WorkManager and kotlinx.serialization ship their own
# consumer rules, so nothing else has to be kept wholesale here. Keeping whole
# packages only stops R8 from shrinking them.

-dontwarn io.ktor.**
-dontwarn kotlinx.coroutines.**
-dontwarn org.slf4j.**

# Lets R8 widen access where needed so it can inline across classes.
-allowaccessmodification

-assumenosideeffects class org.slf4j.Logger {
    public *** debug(...);
    public *** info(...);
    public *** trace(...);
}
