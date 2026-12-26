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
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        // Kept from 0.1/0.2 so Android VPN settings (Always-on) keep pointing at this app.
        applicationId = "com.dku.pixelvpn"
        // The owner's Pixel runs Android 17; 35 keeps the CI emulator image working.
        minSdk = 35
        targetSdk = 37
        // CI run numbers only grow, so every CI build installs over the previous one.
        versionCode = providers.environmentVariable("GITHUB_RUN_NUMBER").orNull?.toIntOrNull()?.plus(100) ?: 4
        versionName = "1.15.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Keep the CI emulator ABI unless explicitly building for a physical Pixel.
        ndk {
            abiFilters += "arm64-v8a"
            if (providers.gradleProperty("pixelOnly").orNull != "true") abiFilters += "x86_64"
        }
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
            if (screenshots) it.systemProperty("user.timezone", "UTC")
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
            manifestPlaceholders["tilePreview"] = providers.gradleProperty("tilePreview").getOrElse("false")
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
    implementation(libs.wireguard)
    implementation(project(":family"))
    implementation(libs.graphics.shapes)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.compose)
    implementation(libs.coroutines.android)
    implementation(libs.appfunctions.runtime)
    ksp(libs.appfunctions.compiler)

    testImplementation(libs.junit)
    if (screenshots) {
        testImplementation(libs.robolectric)
        testImplementation(platform(libs.compose.bom))
        testImplementation(libs.compose.ui.test.junit4)
    }
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.compose.ui.test.accessibility)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.runner)
    androidTestImplementation(libs.espresso.core)
    debugImplementation(libs.compose.ui.test.manifest)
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
