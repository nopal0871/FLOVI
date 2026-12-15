plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.flovi.cola"
    compileSdk = 36

    signingConfigs {
        create("release") {
            storeFile = file(
                System.getenv("FLOVI_KEYSTORE_PATH") ?: "release-keystore.jks"
            )
            storePassword = System.getenv("FLOVI_KEYSTORE_PASSWORD") ?: ""
            keyAlias = System.getenv("FLOVI_KEY_ALIAS") ?: ""
            keyPassword = System.getenv("FLOVI_KEY_PASSWORD") ?: ""
        }
    }

    defaultConfig {
        applicationId = "com.flovi.cola"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }

        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
