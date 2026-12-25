plugins { id("com.android.application") }

android {
    namespace = "inc.fun.joyride.watch"
    compileSdk = 37
    dependenciesInfo { includeInApk = false }
    packaging.jniLibs.keepDebugSymbols += "**/*.so"
    defaultConfig {
        // Google Play services only connects apps with the same name and signature.
        applicationId = "dev.tzach.joyride"
        minSdk = 33
        targetSdk = 36
        // Counts by itself and stays far below the phone's. So Android refuses to put this app over Halo on a phone.
        versionCode = 1
        versionName = "0.13.3"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }
    // Shared with the phone: the messages between the two, and the call.
    sourceSets.named("main") {
        java.directories.add("../kernel/link/src")
        kotlin.directories.add("../kernel/link/src")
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
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "../app/proguard-rules.pro")
            if (releaseStore != null) signingConfig = signingConfigs.getByName("prototype")
        }
        debug {
            applicationIdSuffix = ".debug"
            ndk { abiFilters += "x86_64" }
        }
    }
}

dependencies {
    implementation("androidx.wear:wear-ongoing:1.1.1")
    implementation("com.google.android.gms:play-services-wearable:20.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("io.github.webrtc-sdk:android:150.7871.10")
}
