plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// The CI diagnostics lane deliberately excludes the legacy process-wide hook
// target and its Prefab dependency. Normal builds retain the existing target
// set unless this property is explicitly enabled.
val diagnosticsOnly = providers.gradleProperty("kxDiagnosticsOnly")
    .map(String::toBoolean)
    .getOrElse(false)

android {
    namespace = "com.killerx"
    compileSdk = 34
    ndkVersion = "27.2.12479018"

    defaultConfig {
        minSdk = 21
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        externalNativeBuild {
            cmake {
                cppFlags += ""
                if (diagnosticsOnly) {
                    arguments += "-DKX_BUILD_LEGACY_HOOKS=OFF"
                    targets += "kxdiagnostics"
                }
            }
        }
        ndk {
            abiFilters += if (diagnosticsOnly) {
                listOf("armeabi-v7a", "arm64-v8a", "x86_64")
            } else {
                listOf("armeabi-v7a", "arm64-v8a")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    buildFeatures {
        // ByteHook's Prefab package is needed only by the legacy hook target.
        // Disabling Prefab in diagnostics-only mode prevents Gradle from
        // resolving unsupported x86_64 hook artifacts during CMake configure.
        prefab = !diagnosticsOnly
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
}

dependencies {
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")

    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:4.3")
    if (!diagnosticsOnly) {
        implementation("com.bytedance:bytehook:1.1.1")
    }
}
