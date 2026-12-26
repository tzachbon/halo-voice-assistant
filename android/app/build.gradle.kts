plugins { id("com.android.application") }

android {
    namespace = "inc.fun.joyride"
    compileSdk = 37
    // F-Droid requires the APK signature block to omit Play dependency metadata.
    dependenciesInfo { includeInApk = false }
    // Package native libraries unchanged so builds match with or without the NDK.
    packaging.jniLibs.keepDebugSymbols += "**/*.so"
    // Stored compressed, because the voice on the phone would otherwise more than double the download for everyone. Android unpacks them.
    packaging.jniLibs.useLegacyPackaging = true
    // The voice on the phone is offered only on 64-bit phones, and this file is 18 MB.
    packaging.jniLibs.excludes += "lib/armeabi-v7a/libsherpa-onnx-jni.so"
    defaultConfig {
        applicationId = "dev.tzach.joyride"
        minSdk = 33
        targetSdk = 37
        versionCode = 42
        versionName = "0.13.6"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    sourceSets.named("main") {
        java.directories.add("../kernel/service/src")
        kotlin.directories.add("../kernel/service/src")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    val releaseStore = providers.environmentVariable("SKYDROID_STORE").orNull
    if (releaseStore != null) {
        signingConfigs.create("prototype") {
            storeFile = file(releaseStore)
            storePassword = providers.environmentVariable("SKYDROID_PASSWORD").get()
            keyAlias = "skydroid"
            keyPassword = storePassword
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseStore != null) signingConfig = signingConfigs.getByName("prototype")
        }
        debug {
            applicationIdSuffix = ".debug"
            // For the emulator. Releases stay ARM only.
            ndk { abiFilters += "x86_64" }
        }
    }
}

dependencies {
    implementation("androidx.activity:activity:1.13.0")
    implementation("androidx.browser:browser:1.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("io.github.webrtc-sdk:android:150.7871.10")
    // Not on Maven. gradle/verification-metadata.xml pins the exact file.
    implementation("com.k2fsa:sherpa-onnx-static-link-onnxruntime:2.0.4@aar")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}

// The tests read these files, so a change there has to run them again.
tasks.withType<Test>().configureEach { inputs.dir(rootDir.resolve("../shared")).withPathSensitivity(PathSensitivity.RELATIVE) }
