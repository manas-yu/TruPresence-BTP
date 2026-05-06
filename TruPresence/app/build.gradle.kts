plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Set the Kotlin JVM target (replaces the removed kotlinOptions block in AGP 9.x).
kotlin {
    jvmToolchain(11)
}

android {
    namespace = "com.example.trupresence"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.trupresence"
        minSdk = 26          // KeyStore hardware-backed keys require API 26+
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // ─── DEV ONLY: set this to your PC's local Wi-Fi IP ───────────────────
        // Find it with: ipconfig → IPv4 Address under your Wi-Fi adapter
        // Example: "http://192.168.1.105:5000/api/"
        buildConfigField("String", "BASE_URL", "\"http://10.127.15.175:5000/api/\"")
        
        val jwtSecret = project.findProperty("CHECKIN_JWT_SECRET")?.toString() ?: "587deb1b1ec1fed784e08c7e126077eb8263ed8d9e4c2c46807f581d66705fa4"
        buildConfigField("String", "CHECKIN_JWT_SECRET", "\"$jwtSecret\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    // Core
    implementation(libs.androidx.core.ktx)

    // Lifecycle + ViewModel
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    // Compose BOM (pins all Compose versions consistently)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    // Navigation
    implementation(libs.androidx.navigation.compose)

    // Coroutines
    implementation(libs.kotlinx.coroutines.android)

    // Networking (Retrofit + OkHttp)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.gson)
    implementation(libs.okhttp.logging.interceptor)

    // CameraX
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)

    // Permissions
    implementation(libs.accompanist.permissions)

    // DataStore (JWT token persistence)
    implementation(libs.datastore.preferences)

    // Google Play Services — Location (FusedLocationProviderClient, LocationRequest, etc.)
    implementation(libs.play.services.location)

    // ML Kit — Face Detection (liveness anti-spoofing)
    implementation(libs.mlkit.face.detection)

    // WorkManager — background heartbeat + geofence auto check-out
    implementation(libs.work.runtime.ktx)

    // Testing
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}