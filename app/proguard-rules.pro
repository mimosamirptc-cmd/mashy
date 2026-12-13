# Mashy release (R8) rules. Library consumer rules (Room, Firebase,
# Compose, WorkManager, Health Connect) ship with those libraries;
# only app-specific reflection/serialization surfaces live here.

# kotlinx.serialization (Backup.kt / FoodCatalog.kt @Serializable
# models): generated serializers are looked up reflectively, and the
# backup JSON field names must survive obfuscation so a backup made
# by one release imports into another.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.mashy.walkers.**$$serializer { *; }
-keepclassmembers class com.mashy.walkers.** {
    *** Companion;
}
-keepclasseswithmembers class com.mashy.walkers.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep source file / line numbers in release stack traces (class and
# method names stay obfuscated; this only aids crash triage).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
