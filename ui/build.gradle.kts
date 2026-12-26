plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    // Generates the App Functions service and schema (VpnFunctions.kt) for Gemini.
    id("com.google.devtools.ksp")
}

// SystemUI inflates tile icons in another theme, where app animator IDs cannot be
// resolved. Package both directions as one-shot lists sharing the same vector frames.
@CacheableTask
abstract class GenerateTileFrames : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val template: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction fun generate() {
        val dir = outputDir.dir("drawable").get().asFile.apply { mkdirs() }
        val vector = template.get().asFile.readText()
        fun frame(name: String, link: Float, fill: Float): String {
            val edge = 94 - 80 * fill
            dir.resolve("$name.xml").writeText(vector.replace("{link}", link.toString())
                .replace("{top}", (edge - 15).toString()).replace("{bottom}", (edge + 15).toString()))
            return name
        }
        fun sequence(name: String, frames: List<String>) {
            val items = frames.joinToString("\n") {
                """    <item android:duration="20" android:drawable="@drawable/$it" />"""
            }
            dir.resolve("ic_tile_$name.xml").writeText(
                """<animation-list xmlns:android="http://schemas.android.com/apk/res/android" android:oneshot="true">
$items
</animation-list>
""")
        }
        val off = "ic_tile_off_still"
        val link = "ic_tile_link_still"
        val on = "ic_tile_on_still"
        val trace = listOf(off) + (1 until 16).map { frame("tile_trace_$it", it / 16f, 0f) } + link
        val fill = listOf(link) + (1 until 20).map { frame("tile_fill_$it", 1f, it / 20f) } + on
        sequence("link", trace)
        sequence("off", trace.reversed())
        sequence("on", fill)
        sequence("unfill", fill.reversed())
        sequence("off_rest", listOf(off))
        sequence("link_rest", listOf(link))
        sequence("on_rest", listOf(on))
    }
}

androidComponents.onVariants { variant ->
    val frames = tasks.register<GenerateTileFrames>("generate${variant.name.replaceFirstChar { it.uppercase() }}TileFrames") {
        template.set(layout.projectDirectory.file("src/main/tile.xml"))
    }
    variant.sources.res?.addGeneratedSourceDirectory(frames, GenerateTileFrames::outputDir)
}

// -Pscreenshots=true adds src/screenshotTest (Robolectric renders, compared with goldens).
val screenshots = providers.gradleProperty("screenshots").orNull == "true"

val tilePreview = providers.gradleProperty("tilePreview").orNull == "true"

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
    if (tilePreview) sourceSets["androidTest"].kotlin.directories.add("src/tilePreview/java")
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
            manifestPlaceholders["tilePreview"] = tilePreview.toString()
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
    if (tilePreview) androidTestImplementation(libs.uiautomator)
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
