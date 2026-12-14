plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.finals.lr"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    kotlinOptions {
        jvmTarget = "21"
    }

    defaultConfig {
        applicationId = "com.finals.lr"
        minSdk = 29
        targetSdk = 35
        versionCode = 37
        versionName = "0.7.24"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        // Kunci permanen FinalsLR di luar repo. Password dari env
        // FINALSLR_KEYSTORE_PASSWORD atau file lokal di luar repo
        // (~/.finalslr-signing/password.txt); fallback nilai lama agar
        // build ini tetap jalan. Rotasi password = keputusan James.
        create("finalslr") {
            val keystore = file(
                System.getenv("FINALSLR_KEYSTORE")?.takeIf { it.isNotBlank() }
                    ?: "/home/hatch/workspace/.finalslr-signing/finalslr.keystore",
            )
            if (keystore.exists()) {
                val password = System.getenv("FINALSLR_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
                    ?: file("/home/hatch/workspace/.finalslr-signing/password.txt")
                        .takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: "android"
                storeFile = keystore
                storePassword = password
                keyAlias = System.getenv("FINALSLR_KEY_ALIAS")?.takeIf { it.isNotBlank() } ?: "androiddebugkey"
                keyPassword = password
            }
        }
    }

    buildTypes {
        debug {
            val keystore = file(
                System.getenv("FINALSLR_KEYSTORE")?.takeIf { it.isNotBlank() }
                    ?: "/home/hatch/workspace/.finalslr-signing/finalslr.keystore",
            )
            if (keystore.exists()) {
                signingConfig = signingConfigs.getByName("finalslr")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            val keystore = file(
                System.getenv("FINALSLR_KEYSTORE")?.takeIf { it.isNotBlank() }
                    ?: "/home/hatch/workspace/.finalslr-signing/finalslr.keystore",
            )
            // Gagal keras: release tidak boleh diam-diam jatuh ke debug
            // signing (signature berubah = update ditolak HP).
            val releasePackagingRequested = gradle.startParameter.taskNames.any {
                it.contains("assembleRelease") || it.contains("packageRelease") || it.contains("bundleRelease")
            }
            check(!releasePackagingRequested || keystore.exists()) {
                "Keystore permanen FinalsLR tidak ditemukan di ${keystore.path}; " +
                    "release dibatalkan agar signature tidak berubah. " +
                    "Atur FINALSLR_KEYSTORE bila lokasinya pindah."
            }
            signingConfig = signingConfigs.getByName("finalslr")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

android.sourceSets.getByName("androidTest").assets.srcDir("$projectDir/schemas")

dependencies {
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    implementation(libs.opencv)
    implementation(libs.mlkit.text.recognition)
    ksp(libs.room.compiler)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.rules)
}
