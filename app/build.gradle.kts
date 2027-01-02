import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.baselineprofile)
}

// Push notifications (FCM) switch on once app/google-services.json is there (git-ignored; from the Firebase console).
// Without it the app builds and runs as before; Push.kt checks that Firebase is configured before using it.
if (file("google-services.json").exists()) apply(plugin = "com.google.gms.google-services")

android {
    namespace = "com.example.juke"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.example.juke"
        minSdk = 26
        targetSdk = 36
        versionCode = 38
        versionName = "3.3.2-internal"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Load Spotify credentials from local.properties
        val properties = Properties()
        val localPropertiesFile = rootProject.file("local.properties")
        if (localPropertiesFile.exists()) {
            properties.load(FileInputStream(localPropertiesFile))
        }

        buildConfigField(
            "String",
            "SPOTIFY_TOKEN_URL",
            "\"${properties.getProperty("SPOTIFY_TOKEN_URL", "https://spotdown-kv-worker.meek.workers.dev/spotify-token")}\""
        )
        buildConfigField(
            "String",
            "SHARE_BASE_URL",
            "\"${properties.getProperty("SHARE_BASE_URL", "https://j.rajeet.in")}\""
        )
        buildConfigField(
            "String",
            "SPOTIFY_TOKEN_KEY",
            "\"${properties.getProperty("SPOTIFY_TOKEN_KEY", "")}\""
        )
        buildConfigField(
            "String",
            "POSTHOG_API_KEY",
            "\"${properties.getProperty("POSTHOG_API_KEY", "")}\""
        )
        buildConfigField(
            "String",
            "POSTHOG_HOST",
            "\"${properties.getProperty("POSTHOG_HOST", "")}\""
        )
        // JUKES backend (youtube-music-alexa-skill): first audio source when both are set. The URL
        // is public. The server ignores the key now, but the app's gate still needs it non-blank.
        buildConfigField(
            "String",
            "JUKE_BACKEND_URL",
            "\"${properties.getProperty("JUKE_BACKEND_URL", "https://ms.rajeet.in")}\""
        )
        buildConfigField(
            "String",
            "JUKE_BACKEND_KEY",
            "\"${properties.getProperty("JUKE_BACKEND_KEY", "unused")}\""
        )
        // Rollout flag: false = use only the legacy /audio/ endpoint instead of /v1 prepare + poll.
        buildConfigField(
            "boolean",
            "JUKE_BACKEND_V1",
            properties.getProperty("JUKE_BACKEND_V1", "true")
        )
    }

    androidResources {
        // Strips all languages except English
        localeFilters += "en"
    }

    signingConfigs {
        getByName("debug")
    }

    buildTypes {
        release {
            // AGP 9.3+ DSL: R8 code + resource optimization with the optimize defaults.
            optimization {
                enable = true
                // PostHog's rules keep its whole Session Replay and Surveys packages, which the app
                // never uses; posthog-rules.pro is the same file without those two keeps.
                keepRules { ignoreFrom("com.posthog:posthog-android") }
            }
            proguardFiles("proguard-rules.pro", "posthog-rules.pro")
            // Gradle signs with the debug key only as a placeholder. Run tools/sign-release.sh on the APK
            // before it ships: it adds the release key and the rotation lineage (docs/RELEASE_SIGNING.md).
            signingConfig = signingConfigs.getByName("debug")
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    packaging {
        resources {
            // Build metadata the app never reads at runtime.
            excludes += setOf(
                "META-INF/*.version",
                "META-INF/*.kotlin_module",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
                // Only kotlin-reflect reads these; the app doesn't ship it.
                "**/*.kotlin_builtins",
                // Firebase's .proto sources, never read at runtime.
                "/*.proto",
                // Six identical copies of the Apache-2.0 text; one copy
                // (META-INF/org/jetbrains/...) stays in the APK.
                "META-INF/androidx/**/LICENSE.txt",
                // OkHttp 4.x reads the public suffix list only to check cookie domains (when a
                // CookieJar is set) and in HttpUrl.topPrivateDomain(); the app does neither. If that
                // changes, OkHttp throws IllegalStateException, so drop this exclude first.
                "okhttp3/internal/publicsuffix/publicsuffixes.gz",
                "okhttp3/internal/publicsuffix/NOTICE"
            )
        }
        jniLibs {
            // Compress the .so files in the APK (smaller download); they're extracted on install.
            useLegacyPackaging = true
        }
    }
    dependenciesInfo {
        // Play-only dependency report; this APK is side-loaded from GitHub.
        includeInApk = false
        includeInBundle = false
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging) {
        // FCM uses Firebase's data transport only to export delivery metrics to BigQuery, which is
        // off unless turned on in the manifest. Without it FirebaseMessaging gets a null
        // TransportFactory and skips that export (MessagingAnalytics.logToFirelog). The one class FCM
        // still names, the TransportBackend qualifier, is stubbed in app/src/main/java.
        exclude(group = "com.google.firebase", module = "firebase-datatransport")
        exclude(group = "com.google.android.datatransport", module = "transport-runtime")
        exclude(group = "com.google.android.datatransport", module = "transport-backend-cct")
    }
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.palette)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.navigation.compose)

    // Kotlin
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // Ktor
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.websockets)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.client.logging)
    implementation(libs.ktor.serialization.kotlinx.json)

    // Room
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.compose.foundation.layout)
    ksp(libs.androidx.room.compiler)

    // Media3
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.datasource)
    implementation(libs.androidx.media3.datasource.okhttp)
    // Experimental progressive playback: the backend serves an AAC HLS playlist while it downloads
    implementation(libs.androidx.media3.exoplayer.hls)

    // Coil
    implementation(libs.coil.compose)
    implementation(libs.haze2)
    implementation(libs.haze2.blur)
    implementation(libs.haze2.glass)

    // PostHog
    implementation(libs.posthog.android)

    testImplementation(libs.junit)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}