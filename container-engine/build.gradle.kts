plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.multispace.engine"
    compileSdk = 34

    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-fvisibility=hidden", "-O2")
                // Statically link libc++ into libms_iohook.so (which uses -Wl,-z,max-page-size=16384)
                // so no 4KB-aligned libc++_shared.so is shipped in Android 15/16 16KB clones.
                arguments += listOf("-DANDROID_STL=c++_static")
            }
        }
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildFeatures {
        prefab = true
    }

    packaging {
        jniLibs {
            excludes += setOf("**/libbytehook.so", "**/libshadowhook.so")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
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
    api(project(":common-protocol"))
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
    implementation("com.bytedance:bytehook:1.1.1")
    implementation("androidx.core:core-ktx:1.13.1")
    testImplementation("junit:junit:4.13.2")
}
