plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "uk.co.dbak91.fastfiles"
    compileSdk = 36

    defaultConfig {
        applicationId = "uk.co.dbak91.fastfiles"
        minSdk = 26
        targetSdk = 36
        versionCode = 11
        versionName = "2.1.6"
    }

    signingConfigs {
        val ksFile = rootProject.file("release-signing/fastfiles-release.p12")
        val pass = System.getenv("FASTFILES_SIGNING_PASSWORD")
        if (ksFile.exists() && !pass.isNullOrBlank()) {
            create("release") {
                storeFile = ksFile
                storeType = "PKCS12"
                storePassword = pass
                keyAlias = "fastfiles-release"
                keyPassword = pass
            }
        }
    }

    buildTypes {
        release {
            // Keep open-source bytecode and resource paths unobfuscated for AV transparency.
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.findByName("release")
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
    // Zero heavy dependencies — pure native Android SDK + Kotlin stdlib for instant launch and tiny APK.
}
