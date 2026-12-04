plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Numero di versione: su GitHub Actions cresce a ogni compilazione, così ogni APK nuovo si installa sopra il vecchio
val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

// Chiave di firma fissa (dai secret di GitHub): con la stessa chiave Android permette di aggiornare l'app
val keystorePath: String? = System.getenv("ISESU_KEYSTORE")

android {
    namespace = "it.zimu96.jwtv"
    compileSdk = 35

    defaultConfig {
        applicationId = "it.zimu96.jwlibrixtv"
        minSdk = 29
        targetSdk = 35
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
        // Solo italiano: meno risorse, APK più piccolo
        resourceConfigurations += "it"
    }

    signingConfigs {
        create("fissa") {
            if (keystorePath != null) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("ISESU_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ISESU_KEY_ALIAS") ?: "isesu"
                keyPassword = System.getenv("ISESU_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // App leggera per la Chromecast HD: codice e risorse inutili tolti
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keystorePath != null) {
                signingConfig = signingConfigs.getByName("fissa")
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
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
}
