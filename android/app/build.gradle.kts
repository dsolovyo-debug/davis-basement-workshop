plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.davisbasement.workshop"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.davisbasement.workshop"
        // 29 = Android 10: the in-app updater uses MediaStore.Downloads, which doesn't exist below 10.
        minSdk = 29
        targetSdk = 36  // Google Play: new apps must target Android 16 (API 36) since 2026-08-31
        // CI passes -PciVersionCode / -PciVersionName (from the GitHub run number) so every build
        // installs as an update and the in-app updater can tell old from new (Claude 2026-12-04).
        versionCode = (project.findProperty("ciVersionCode") as String?)?.toIntOrNull() ?: 1
        versionName = (project.findProperty("ciVersionName") as String?) ?: "1.0.1"
    }

    // Permanent signing key, supplied only by GitHub Actions secrets (never stored in the repo).
    // Without it each CI run signs with a new throwaway debug key, and Android refuses to install
    // the next build over the old one ("App not installed"). Same setup as OBD2 Pro Link.
    val keystorePath = System.getenv("ANDROID_KEYSTORE_FILE")
    val hasPermanentKey = !keystorePath.isNullOrBlank() && file(keystorePath).exists()
    signingConfigs {
        if (hasPermanentKey) {
            create("permanent") {
                storeFile = file(keystorePath!!)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            if (hasPermanentKey) signingConfig = signingConfigs.getByName("permanent")
        }
        release {
            if (hasPermanentKey) signingConfig = signingConfigs.getByName("permanent")
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
}
