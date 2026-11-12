plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    // Generates the App Functions service and schema (VpnFunctions.kt) for Gemini.
    id("com.google.devtools.ksp")
}

// -Pscreenshots=true adds src/screenshotTest (Robolectric renders, compared with goldens).
val screenshots = providers.gradleProperty("screenshots").orNull == "true"

android {
    namespace = "com.dku.pixelvpn"
    compileSdk = 37

    defaultConfig {
        // Kept from 0.1/0.2 so Android VPN settings (Always-on) keep pointing at this app.
        applicationId = "com.dku.pixelvpn"
        // The owner's Pixel runs Android 17; 35 keeps the CI emulator image working.
        minSdk = 35
        targetSdk = 37
        // CI run numbers only grow, so every CI build installs over the previous one.
        versionCode = providers.environmentVariable("GITHUB_RUN_NUMBER").orNull?.toIntOrNull()?.plus(100) ?: 4
        versionName = "1.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The Pixel (arm64) and the CI emulator (x86_64); WireGuard ships a native library per ABI.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    lint { disable += "UseKtx" }
    if (screenshots) sourceSets["test"].kotlin.directories.add("src/screenshotTest/java")
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("screenshots", providers.gradleProperty("screenshots").orNull ?: "")
            it.systemProperty("screenshotDir", layout.buildDirectory.dir("screenshots").get().asFile.absolutePath)
            it.systemProperty("goldenDir", file("src/screenshotTest/goldens").absolutePath)
            it.systemProperty("recordGoldens", providers.gradleProperty("recordGoldens").orNull ?: "")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-pixel.pro")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }
    packaging {
        resources { excludes += listOf("DebugProbesKt.bin", "kotlin-tooling-metadata.json", "META-INF/*.version") }
        // The WireGuard native library loads straight from the APK.
        jniLibs { useLegacyPackaging = false }
    }
}

dependencies {
    implementation("com.wireguard.android:tunnel:1.0.20260102")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.material3:material3:1.5.0-rc01")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.graphics:graphics-shapes:1.1.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("androidx.appfunctions:appfunctions:1.0.0-rc01")
    ksp("androidx.appfunctions:appfunctions-compiler:1.0.0-rc01")

    testImplementation("junit:junit:4.13.2")
    if (screenshots) {
        testImplementation("org.robolectric:robolectric:4.14.1")
        testImplementation(platform("androidx.compose:compose-bom:2026.09.00"))
        testImplementation("androidx.compose.ui:ui-test-junit4")
    }
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.09.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.compose.ui:ui-test-accessibility")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// Owner key from CI secrets (the same four as Earbuds). Without it the debug identity is used.
val ownerKeystore = providers.environmentVariable("HUSH_KEYSTORE").orNull?.let(::file)?.takeIf { it.isFile }
android {
    signingConfigs {
        if (ownerKeystore != null) create("owner") {
            storeFile = ownerKeystore
            storePassword = providers.environmentVariable("HUSH_KEYSTORE_PASSWORD").orNull
            keyAlias = providers.environmentVariable("HUSH_KEY_ALIAS").orNull
            keyPassword = providers.environmentVariable("HUSH_KEY_PASSWORD").orNull
        }
    }
    buildTypes { release { signingConfig = signingConfigs.findByName("owner") ?: signingConfigs.getByName("debug") } }
}
