import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.gus.pyroigniter"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.gus.pyroigniter"
        minSdk = 26
        targetSdk = 36           // Google Play: new apps and updates must target Android 16 from Aug 31 2026
        versionCode = 23
        versionName = "3.18"
        // GitHub repo ("owner/name") whose Releases hold the APKs. Can also be set in the app (⋮ → App updates).
        buildConfigField("String", "UPDATE_REPO", "\"${project.findProperty("updateRepo") ?: ""}\"")
    }

    // One permanent key for every build, so each new APK installs over the old one (no uninstall, no data loss).
    // keystore/ is never published; back it up. Without it, builds fall back to the debug key.
    val ks = rootProject.file("keystore/keystore.properties")
    signingConfigs {
        if (ks.exists()) create("pyro") {
            val p = Properties().apply { ks.inputStream().use { load(it) } }
            storeFile = rootProject.file(p.getProperty("storeFile"))
            storePassword = p.getProperty("storePassword")
            keyAlias = p.getProperty("keyAlias")
            keyPassword = p.getProperty("keyPassword")
        }
    }

    // Two builds from the same code:
    //   github — sideloaded APK that updates itself from the GitHub repo (INTERNET + REQUEST_INSTALL_PACKAGES)
    //   play   — Google Play (App Bundle). Play does the updating: no self-updater, no internet permission at all.
    flavorDimensions += "store"
    productFlavors {
        create("github") { dimension = "store" }
        create("play") { dimension = "store" }
    }

    buildTypes {
        val key = if (ks.exists()) signingConfigs.getByName("pyro") else signingConfigs.getByName("debug")
        debug { signingConfig = key }
        release {
            isMinifyEnabled = false
            signingConfig = key
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
