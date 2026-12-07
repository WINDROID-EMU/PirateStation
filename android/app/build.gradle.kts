plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val ciBuildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0

android {
    namespace = "com.duckstation.android"
    compileSdk = 34
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.piratestation.android"
        minSdk = 30
        targetSdk = 34
        versionCode = if (ciBuildNumber > 0) ciBuildNumber else 1
        versionName = if (ciBuildNumber > 0) "1.0.$ciBuildNumber" else "1.0-local"

        buildConfigField("int", "BUILD_NUMBER", "$ciBuildNumber")
        buildConfigField("String", "GITHUB_REPO", "\"WINDROID-EMU/PirateStation\"")

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                targets += listOf("duckstation-android")
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DENABLE_OPENGL=ON",
                    "-DENABLE_VULKAN=ON"
                )
            }
        }
    }

    buildFeatures {
        buildConfig = true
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

    externalNativeBuild {
        cmake {
            path = file("../../CMakeLists.txt")
            version = "3.31.6"
        }
    }
}

dependencies {
    implementation("org.libtorrent4j:libtorrent4j:2.1.0-33")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:2.1.0-33")
}
