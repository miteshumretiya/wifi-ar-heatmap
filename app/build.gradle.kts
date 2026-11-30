plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.wifiar"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.wifiar"
        minSdk = 24          // ARCore needs Android 7.0+
        targetSdk = 35
        versionCode = 2
        versionName = "2.0"
    }

    // Fixed debug key (committed on purpose, it's not secret) so each new build installs
    // over the previous one without uninstalling.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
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

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("com.google.ar:core:1.45.0")
}
