plugins {
    // AGP 8.9.1 is the minimum that supports compileSdk 36
    // (Android 16); it requires Gradle 8.11.1+ (wrapper) and JDK 17.
    // Kotlin/KSP stay on the matched 2.0.20 pair.
    id("com.android.application") version "8.9.1" apply false
    id("org.jetbrains.kotlin.android") version "2.0.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.20" apply false
    id("com.google.devtools.ksp") version "2.0.20-1.0.25" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.0.20" apply false
    id("com.google.gms.google-services") version "4.4.2" apply false
}
