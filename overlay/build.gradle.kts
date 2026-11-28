plugins {
    id("com.android.application")
}

android {
    namespace = "com.win11tv.overlay.tvsettings"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.win11tv.overlay.tvsettings"
        minSdk = 21
        targetSdk = 34
        versionCode = 1
        versionName = "1.0.0"
    }

    androidResources {
        // stub.apk exposes the (private) TvSettings styles we need to reference
        // as the parent of our overlay style. It is only used for linking.
        additionalParameters.add("-I")
        additionalParameters.add(file("stub.apk").absolutePath)
    }

    signingConfigs {
        create("platform") {
            // AOSP platform test key. This device (atvX) uses the standard AOSP
            // test keys, and Android only allows installing a non-system overlay
            // when it is signed with the platform certificate.
            storeFile = file("platform.p12")
            storeType = "PKCS12"
            storePassword = "android"
            keyAlias = "platform"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("platform")
        }
        getByName("release") {
            signingConfig = signingConfigs.getByName("platform")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
