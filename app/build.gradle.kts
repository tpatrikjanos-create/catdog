import java.util.Base64 as B64
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// A GitHub Actions futás sorszáma a verziószám, így minden új APK frissítésként települ
val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "com.tpj.catdog"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.catdog.catdog"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
        // Értesítés-küldő kulcs: a GitHub "FCM_SA" titkos változóból kerül az appba, a repóba nem.
        val sa = System.getenv("FCM_SA") ?: ""
        buildConfigField("String", "SA_B64", "\"" + B64.getEncoder().encodeToString(sa.trim().toByteArray()) + "\"")
    }

    // Közös aláíró kulcs: minden felhőben fordított APK ugyanazzal a kulccsal készül,
    // így az új verzió adatvesztés nélkül települ a régire.
    signingConfigs {
        create("shared") {
            storeFile = rootProject.file("keystore/catdog.jks")
            storePassword = "catdogpass"
            keyAlias = "catdog"
            keyPassword = "catdogpass"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-messaging")
}
