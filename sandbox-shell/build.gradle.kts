plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.multispace.shell"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.multispace.shell.tpl"
        minSdk = 24
        // Deliberately target 29 inside clone shells for broader legacy target app compatibility
        // while staying well above Android 14's minimum installable targetSdk (23).
        @Suppress("ExpiredTargetSdkVersion")
        targetSdk = 29
        versionCode = 100
        versionName = "1.0.0"
    }

    flavorDimensions += "abi"
    productFlavors {
        create("arm64") {
            dimension = "abi"
            ndk { abiFilters += listOf("arm64-v8a") }
        }
        create("arm32") {
            dimension = "abi"
            ndk { abiFilters += listOf("armeabi-v7a") }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isDebuggable = false
            // Template APK is stripped & re-signed per-clone on-device by ApkRepackager
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
            pickFirsts += setOf("**/libbytehook.so", "**/libshadowhook.so", "**/libc++_shared.so")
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
    implementation(project(":container-engine"))
    implementation("androidx.core:core-ktx:1.13.1")
}
