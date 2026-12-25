// A throwaway app that times a small picture model on a phone. It is not part of Co Cam.
plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.jazztong.picturetest"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "io.github.jazztong.picturetest"
        minSdk = 31
        targetSdk = 36
        val build = providers.gradleProperty("buildNumber").getOrElse("1").toInt()
        versionCode = build
        versionName = "0.1.$build"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("../app/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("debug")
            ndk { abiFilters += "arm64-v8a" }
        }
    }

    packaging {
        jniLibs {
            // The AI chip loads its own part from a real file, not from inside the APK.
            useLegacyPackaging = true
            // Parts for chips from before 2023.
            excludes += listOf("V66", "V68", "V69", "V73").flatMap {
                listOf("**/libQnnHtp${it}*.so", "**/libQnnDsp${it}*.so")
            } + "**/libQnnDsp.so"
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "4g"
            it.testLogging.showStandardStreams = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Version 1.29.0 needs minutes for a step that takes 1.28.0 seconds.
    val onnx = "1.28.0"
    implementation("com.microsoft.onnxruntime:onnxruntime-android:$onnx")
    // Qualcomm's add-on only runs on phones. trial/aichip.py checks the pieces with these same versions.
    releaseImplementation("com.qualcomm.qti:onnxruntime-android-qnn:2.9.0")
    releaseImplementation("com.qualcomm.qti:qnn-runtime:2.53.0")

    // Draws a whole picture on the build machine, which is much quicker at it than its emulator.
    testImplementation("com.microsoft.onnxruntime:onnxruntime:$onnx")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("junit:junit:4.13.2")

    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
