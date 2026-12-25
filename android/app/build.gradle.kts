import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    // No `kotlin.android`: AGP 9 has Kotlin built in and rejects the plugin outright.
    // See the note in the root build.gradle.kts.
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

/**
 * The MedLenX VL key is read from android/local.properties (git-ignored) so it never
 * lands in version control.
 *
 * SECURITY: BuildConfig fields are compiled into the APK and are trivially extractable
 * by anyone who unpacks it. Treat this key as expendable and rate-limited. For a
 * production release, proxy the call through your own backend instead.
 */
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun secret(key: String): String =
    (localProps.getProperty(key) ?: System.getenv(key) ?: "").trim()

val medLenXVlKey: String = listOf(
    localProps.getProperty("MEDLENX_VL_API_KEY"), System.getenv("MEDLENX_VL_API_KEY"),
    localProps.getProperty("OPENROUTER_API_KEY"), System.getenv("OPENROUTER_API_KEY"),
).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
// Numbered slots take precedence; a blank property still permits an environment value.
val openRouterKeys = (1..3).map { index ->
    val name = "OPENROUTER_API_KEY_$index"
    listOf(localProps.getProperty(name), System.getenv(name))
        .firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
}
fun buildConfigString(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"")
    .replace("\n", "\\n").replace("\r", "\\r") + "\""
val firebaseApiKey = secret("FIREBASE_API_KEY")
val firebaseAppId = secret("FIREBASE_APP_ID")
val firebaseProjectId = secret("FIREBASE_PROJECT_ID")

/**
 * Mapbox public access token, read from the same local.properties (git-ignored) as
 * the MedLenX VL key so it never reaches version control.
 *
 * LEFT BLANK ON PURPOSE. With no token the heatmap falls back to the offline
 * Canvas dot map and the rest of the app is unaffected, so a bare checkout still
 * builds and runs. Add `MAPBOX_ACCESS_TOKEN=pk.***` to android/local.properties to
 * switch the heatmap to Mapbox tiles.
 */
val mapboxToken: String = secret("MAPBOX_ACCESS_TOKEN")

android {
    namespace = "com.medlenx.lab"
    // 37, not 36: haze-android 1.7.3 and the Compose 1.12.0 artifacts it pulls in both
    // declare minCompileSdk 37, and :app:checkDebugAarMetadata fails the build otherwise.
    // Deliberately NOT raising targetSdk alongside it - compileSdk only decides which
    // APIs are visible at compile time, while targetSdk opts into new runtime behaviour,
    // which this app has not been tested against.
    compileSdk = 37

    defaultConfig {
        applicationId = "com.medlenx.lab"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "MEDLENX_VL_API_KEY", buildConfigString(medLenXVlKey))
        openRouterKeys.forEachIndexed { index, value ->
            buildConfigField("String", "OPENROUTER_API_KEY_${index + 1}", buildConfigString(value))
        }
        buildConfigField("String", "FIREBASE_API_KEY", "\"$firebaseApiKey\"")
        buildConfigField("String", "FIREBASE_APP_ID", "\"$firebaseAppId\"")
        buildConfigField("String", "FIREBASE_PROJECT_ID", "\"$firebaseProjectId\"")
        // Blank means "no Mapbox"; the heatmap renders its offline fallback instead.
        buildConfigField("String", "MAPBOX_ACCESS_TOKEN", "\"$mapboxToken\"")
        // The Maps SDK's PRIMARY token mechanism: on inflation it reads
        // R.string.mapbox_access_token itself. Preferred over calling
        // MapboxOptions.accessToken, which lives in com.mapbox.common - an artifact
        // the SDK declares with `implementation` scope, so it is not reliably on a
        // consumer's compile classpath. A resValue also keeps the token out of git,
        // since it is generated from local.properties at build time.
        resValue("string", "mapbox_access_token", mapboxToken)
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Signed with the debug key until a real keystore is supplied.
            signingConfig = signingConfigs.named("debug").get()
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        // AGP 9 disables resValues by default, exactly like buildConfig. Without
        // this, the mapbox_access_token resValue below fails configuration with
        // "defaultConfig contains custom resource values, but the feature is
        // disabled" - at configuration time, before any compilation happens.
        resValues = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            // JAR indexes are not useful in an APK and the Google auth libraries
            // both ship one, causing mergeDebugJavaResource to fail.
            excludes += "/META-INF/INDEX.LIST"
            // Apache HTTP JARs contain duplicate dependency indexes. Exclude the
            // index (not the libraries or their license files) from the APK.
            excludes += "META-INF/DEPENDENCIES"
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

/*
 * AGP 9 removed the `android.kotlinOptions` block; the JVM target now lives on the
 * Kotlin extension. Pattern taken from android/nowinandroid's KotlinAndroid.kt,
 * which compiles under this exact AGP/Kotlin pair.
 */
kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

/* ------------------------------------------------------------------------
 * Bundled datasets.
 *
 * The standalone app ships the same datasets the FastAPI backend served, so the
 * MedEx index / NEML / DGDA / TRIPS / geofence features work with no server.
 *
 * They are COMMITTED under src/main/assets/data/, so this module builds from a
 * bare checkout of this branch with nothing outside it. That is deliberate: the
 * branch is meant to be downloaded and compiled on its own.
 *
 * `refreshMedLenXAssets` re-copies them from an external data/ directory, but
 * only when asked for with -Pmedlenx.dataDir=/abs/path. It never runs on its
 * own, so a build cannot clobber the committed files.
 * ------------------------------------------------------------------------- */
val assetDataDir = layout.projectDirectory.dir("src/main/assets/data")

val bundledDatasets = listOf(
    "medex_full.json",      // 16 MB - full MedEx catalogue, streamed at runtime
    "bd_locations.json",    // 8 divisions / 64 districts / 508 upazilas cascade
    "bd_geo.json",          // district centroids for geofencing
    "neml_list.json",       // DGDA National Essential Medicines List
    "trips_waiver.json",    // LDC TRIPS waiver watch list
    "dgda_prices.json",     // MRP ceilings / banned / price-adjusted flags
    "health_days.json",     // WHO / UN health-day calendar
    "pharma_jobs.json",     // job board seed
    "pharma_news.json",     // news seed
)

val refreshSource: File? = (project.findProperty("medlenx.dataDir") as String?)
    ?.let { file(it) }

val refreshMedLenXAssets = tasks.register<Copy>("refreshMedLenXAssets") {
    group = "medlenx"
    description = "Re-copies the datasets from -Pmedlenx.dataDir into the APK assets."
    if (refreshSource != null) {
        from(refreshSource) { include(bundledDatasets) }
    }
    into(assetDataDir)
    onlyIf { refreshSource != null }
}

/**
 * Fails the build instead of producing an APK whose drug index is silently
 * empty - the failure mode the old copy-at-build-time arrangement degraded into.
 */
val checkMedLenXAssets = tasks.register("checkMedLenXAssets") {
    group = "medlenx"
    description = "Verifies every bundled dataset is present in the APK assets."
    doLast {
        val missing = bundledDatasets.filter { !assetDataDir.file(it).asFile.isFile }
        check(missing.isEmpty()) {
            "Missing bundled datasets under src/main/assets/data: $missing. " +
                "Restore them, or run ./gradlew refreshMedLenXAssets " +
                "-Pmedlenx.dataDir=/abs/path/to/data"
        }
    }
}

tasks.named("preBuild") { dependsOn(checkMedLenXAssets) }

dependencies {
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // Firestore 25.1.1's gRPC core needs matching API/transport artifacts.
    // Enforce the entire BOM: ordinary implementation dependencies do not force
    // Gradle to downgrade a newer transitive grpc-api selected elsewhere.
    implementation(enforcedPlatform("io.grpc:grpc-bom:1.62.2"))
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore-ktx")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.1")

    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)

    /*
     * Mapbox Maps SDK v11 + its Jetpack Compose extension, to match the web app's
     * Leaflet/OpenStreetMap heatmap.
     *
     * The `-ndk27` variants are deliberate. This app targets SDK 36, and Android 15+
     * devices configured with 16 KB page sizes cannot load a native library built
     * for 4 KB pages -- the plain `com.mapbox.maps:android` artifact would crash on
     * exactly those devices. NDK 27 is the version that emits 16 KB-aligned output.
     *
     * Note the SDK pulls in Google Play Services from v11.8.0 (for an HTTP/3
     * client). See docs.mapbox.com "Removing Google Play dependency" to strip it.
     */
    implementation("com.mapbox.maps:android-ndk27:11.31.0")
    implementation("com.mapbox.extension:maps-compose-ndk27:11.31.0")

    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.coil.compose)
    implementation(libs.osmdroid.android)
    // Only haze core is needed: the bar uses an explicit HazeStyle to match
    // Figma's rgba(255,255,255,0.92) + blur(12px), not a HazeMaterials preset.
    implementation(libs.haze)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
