plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.roborazzi)
}

// The shared debug key is not in this public repo. See scripts/build-apk.sh.
val sharedKey = rootProject.file("signing/debug.keystore")

android {
    namespace = "io.github.zyvrae.aicam"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "io.github.zyvrae.aicam"
        minSdk = 26
        targetSdk = 37
        versionCode = providers.gradleProperty("aicam.versionCode").get().toInt().coerceAtLeast(1)
        versionName = "0.1.$versionCode"
        buildConfigField("String", "COACH_ADDRESS", "\"${providers.gradleProperty("aicam.coachAddress").get()}\"")
    }
    signingConfigs {
        getByName("debug") {
            if (sharedKey.exists()) {
                storeFile = sharedKey
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }
    buildTypes {
        // Same id and key as ever, but not open to a debugger: Android runs such an app without most of its speed.
        debug { applicationIdSuffix = ".debug"; isDebuggable = false }
        release { isMinifyEnabled = true; isShrinkResources = true }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests {
        isIncludeAndroidResources = true
        all {
            it.maxHeapSize = "2g"
            it.maxParallelForks = 4
            it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
            // The face tests use pictures that are not in this public repo. Without them those tests are skipped.
            providers.gradleProperty("aicam.pictures").orNull?.let { folder -> it.systemProperty("aicam.pictures", folder); it.inputs.dir(folder) }
            providers.gradleProperty("aicam.bursts").orNull?.let { folder -> it.systemProperty("aicam.bursts", folder); it.outputs.upToDateWhen { false } }
            providers.gradleProperty("aicam.speed").orNull?.let { yes -> it.systemProperty("aicam.speed", yes); it.outputs.upToDateWhen { false } }
            it.testLogging.showStandardStreams = true
        }
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.compose)
    implementation(libs.camera.extensions)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
