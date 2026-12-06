plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.thanhle.bandoviet"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.thanhle.bandoviet"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }

    signingConfigs {
        create("fixed") {
            // Khoá cố định để cài đè bản mới không phải gỡ app
            storeFile = file("bandoviet.keystore")
            storePassword = "bandoviet"
            keyAlias = "bandoviet"
            keyPassword = "bandoviet"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("fixed")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    androidResources { noCompress += listOf("pbf", "json", "png") }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation("org.maplibre.gl:android-sdk:11.11.0")
}
