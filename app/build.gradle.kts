import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("kotlinx-serialization")
    id("com.google.gms.google-services")
}

// Release signing inputs (see signingConfigs below). Read once at
// configuration time; values are never printed or committed.
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
fun releaseSigningValue(envName: String, propertyName: String): String? =
    System.getenv(envName)?.takeIf { it.isNotBlank() }
        ?: localProperties.getProperty(propertyName)?.takeIf { it.isNotBlank() }
val releaseStorePath = releaseSigningValue(
    "MASHY_RELEASE_STORE_FILE", "mashy.release.storeFile"
)
val releaseStoreFile = releaseStorePath?.let { path ->
    val candidate = File(path)
    if (candidate.isAbsolute) candidate else rootProject.file(path)
}
val releaseStorePassword = releaseSigningValue(
    "MASHY_RELEASE_STORE_PASSWORD", "mashy.release.storePassword"
)
val releaseKeyAlias = releaseSigningValue(
    "MASHY_RELEASE_KEY_ALIAS", "mashy.release.keyAlias"
)
val releaseKeyPassword = releaseSigningValue(
    "MASHY_RELEASE_KEY_PASSWORD", "mashy.release.keyPassword"
)
val googleMapsApiKey = releaseSigningValue(
    "GOOGLE_MAPS_API_KEY", "google.maps.apiKey"
).orEmpty()
val releaseSigningConfigured = releaseStoreFile?.exists() == true &&
    releaseStorePassword != null && releaseKeyAlias != null &&
    releaseKeyPassword != null

android {
    namespace = "com.mashy.walkers"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mashy.walkers"
        minSdk = 26
        targetSdk = 36
        // versionCode policy: bump for EVERY Play upload (internal,
        // closed or production) and never reuse a code Play has
        // seen, even for a rejected/withdrawn release. versionName
        // is the user-visible label and may stay or move with it.
        versionCode = 1
        versionName = "1.0.0"

        manifestPlaceholders["MAPS_API_KEY"] = googleMapsApiKey
        buildConfigField(
            "boolean", "GOOGLE_MAPS_ENABLED",
            googleMapsApiKey.isNotBlank().toString()
        )
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // BP: Cloudflare push Worker base URL, e.g.
        // "https://mashy-push.<account>.workers.dev". EMPTY =
        // push sending fully disabled (no notify calls, no topic
        // subscription, honest open-app Buddy copy). Mahmoud fills
        // this in after deploying push-worker/ himself (its README
        // has the steps); no secret ever goes here — the URL is
        // public and every call carries a Firebase ID token.
        buildConfigField("String", "PUSH_WORKER_URL", "\"https://mashy-push.mimosamirptc.workers.dev\"")

        // Map tile provider config (RouteMap.kt). Templates use
        // {z}/{x}/{y} placeholders. Defaults: OpenStreetMap tiles
        // (light) and Esri World Dark Gray Base (dark), both
        // keyless, with their required attribution below. Before
        // scaling on Play, the operator must confirm entitlement
        // under each provider's tile policy (OSMF tile usage
        // policy: identifying User-Agent, visible attribution,
        // >=7-day caching, max 2 download threads, no bulk/
        // prefetch/offline download — RouteMap enforces these)
        // or point these templates at a provider/server they are
        // entitled to use. No API key is invented or stored here;
        // if a chosen provider needs one, the operator supplies
        // their own template. Attribution must always match the
        // configured provider.
        buildConfigField("String", "MAP_TILE_URL_LIGHT", "\"https://tile.openstreetmap.org/{z}/{x}/{y}.png\"")
        buildConfigField("String", "MAP_TILE_URL_DARK", "\"https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Dark_Gray_Base/MapServer/tile/{z}/{y}/{x}\"")
        buildConfigField("String", "MAP_ATTRIBUTION_LIGHT", "\"© OpenStreetMap contributors\"")
        buildConfigField("String", "MAP_ATTRIBUTION_DARK", "\"Esri, HERE, Garmin, © OpenStreetMap contributors, and the GIS user community\"")
    }

    // Stable debug signing key (app/keystore/debug.keystore — see its
    // README). Without this, every CI runner signs with a fresh temporary
    // debug key and Android refuses to install the new APK over the old
    // one, forcing an uninstall that wipes the user's data. This is a
    // DEBUG key only (standard debug credentials); never use it for a
    // release / Play Store build.
    signingConfigs {
        // NOTE: AGP already creates a built-in signing config named
        // "debug" — create("debug") throws at configuration time
        // ("Cannot add a SigningConfig with name 'debug' … already
        // exists", CI run 46524072008). Configure the existing one.
        getByName("debug") {
            storeFile = file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
            storeType = "PKCS12"
        }
        // Release (Play upload) signing: supplied from the
        // environment or the git-ignored root local.properties —
        // NEVER committed. Recognised keys:
        //   MASHY_RELEASE_STORE_FILE / mashy.release.storeFile
        //   MASHY_RELEASE_STORE_PASSWORD / mashy.release.storePassword
        //   MASHY_RELEASE_KEY_ALIAS / mashy.release.keyAlias
        //   MASHY_RELEASE_KEY_PASSWORD / mashy.release.keyPassword
        // The store-file path is resolved relative to the repo root
        // when it is not absolute. When any value is missing the
        // release build type below stays unsigned (bundleRelease
        // still produces an AAB, but Play will refuse it) instead
        // of silently falling back to the debug key.
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
            // Delivered APKs are tested on a real phone: a debuggable
            // Compose build runs far slower (JIT/no AOT optimisation)
            // and made taps lag seconds. Keep debug signing/install-over.
            isDebuggable = false
            // M51/debug testing keeps auto-route available.
            buildConfigField("boolean", "AUTO_ROUTE_AVAILABLE", "true")
        }
        release {
            // Play AAB: R8 minify + resource shrinking on. The
            // debug build above is untouched (stable debug key,
            // install-over preserved).
            // Play/release: auto-route hidden and forced off until
            // background-location/FGS declaration is approved.
            buildConfigField("boolean", "AUTO_ROUTE_AVAILABLE", "false")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (releaseSigningConfigured) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        // BP: BuildConfig.PUSH_WORKER_URL (below).
        buildConfig = true
    }

    bundle {
        language {
            // Mashy switches Arabic/English in-app, independent of
            // the device locale: Play language splits could strip
            // the Arabic resources from an English-locale install
            // (or vice versa), so ship every language in the base.
            enableSplit = false
        }
    }

    // B1: exportSchema = true (MashyDatabase) writes the Room schema
    // JSON here; the migration test reads it from androidTest assets.
    sourceSets {
        getByName("androidTest") {
            assets.srcDir("$projectDir/schemas")
        }
        getByName("debug") {
            assets.srcDir("$projectDir/schemas")
        }
    }

    testOptions { unitTests.isIncludeAndroidResources = true; unitTests.all { it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2") } }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.5")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3:1.3.0")
    implementation("androidx.compose.material:material-icons-extended:1.7.0")

    // Material (Views) — provides the Theme.Material3.DayNight.NoActionBar
    // parent used by Theme.Mashy in res/values/themes.xml. The Compose
    // material3 library does not provide XML themes.
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // Room (offline-first local storage)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // WorkManager (end-of-day reminder, background sync)
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    // Health Connect (automatic step sync)
    implementation("androidx.health.connect:connect-client:1.1.0-alpha11")

    // DataStore (settings / step-counter baseline)
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Firebase (BoM 33.7.0) — Auth, Firestore, Cloud Messaging
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-auth-ktx")
    implementation("com.google.firebase:firebase-firestore-ktx")
    implementation("com.google.firebase:firebase-messaging-ktx")
    // Google Sign-In (play-services-auth) for Firebase Auth
    implementation("com.google.android.gms:play-services-auth:21.2.0")
    implementation("com.google.android.gms:play-services-maps:19.0.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.13")
    testImplementation("androidx.room:room-testing:2.6.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    // R1: Roborazzi screenshot tests on the JVM (Robolectric NATIVE
    // graphics, no emulator). Record-mode tolerant: captures assert
    // non-blank and write under build/outputs/roborazzi; uploading
    // them as a CI artifact needs a workflow change (Claude branch).
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.32.2")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.32.2")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    // B1: MigrationTestHelper for the v13 -> v14 migration test.
    androidTestImplementation("androidx.room:room-testing:2.6.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}
