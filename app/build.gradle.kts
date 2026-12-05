plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val fixedKeystorePath: String? = System.getenv("KEYSTORE_PATH")?.takeIf { it.isNotBlank() }

android {
    namespace = "com.win11tv.launcher"
    compileSdk = 34

    signingConfigs {
        if (fixedKeystorePath != null) {
            create("fixed") {
                storeFile = file(fixedKeystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    defaultConfig {
        applicationId = "com.win11tv.launcher"
        minSdk = 21
        targetSdk = 34
        versionCode = 7
        versionName = "1.2.3"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (fixedKeystorePath != null) {
                signingConfig = signingConfigs.getByName("fixed")
            }
        }
        debug {
            isDebuggable = true
            if (fixedKeystorePath != null) {
                signingConfig = signingConfigs.getByName("fixed")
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
        viewBinding = true
    }

    // Dex disimpan tanpa kompresi di dalam APK agar ART bisa memetakan
    // (mmap) langsung dari file. Kalau dikompres, ART mengekstrak dex ke
    // memori dan itu memakan ~10 MB RAM private.
    packaging {
        dex {
            useLegacyPackaging = false
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.cardview:cardview:1.0.0")
}
