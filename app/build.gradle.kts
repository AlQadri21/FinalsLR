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
        versionCode = 26
        versionName = "0.7.13"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        // Kunci permanen FinalsLR di luar repo agar tanda tangan APK tidak
        // pernah berubah antar build/mesin; fallback debug bila file absen.
        create("finalslr") {
            val keystore = file("/home/hatch/workspace/.finalslr-signing/finalslr.keystore")
            if (keystore.exists()) {
                storeFile = keystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        debug {
            val keystore = file("/home/hatch/workspace/.finalslr-signing/finalslr.keystore")
            if (keystore.exists()) {
                signingConfig = signingConfigs.getByName("finalslr")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            val keystore = file("/home/hatch/workspace/.finalslr-signing/finalslr.keystore")
            signingConfig = if (keystore.exists()) {
                signingConfigs.getByName("finalslr")
            } else {
                signingConfigs.getByName("debug")
            }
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
