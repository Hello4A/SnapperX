import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
}

val releaseKeystoreFile = rootProject.file("keystore.properties")
val releaseKeystore = Properties().apply {
    if (releaseKeystoreFile.isFile) releaseKeystoreFile.inputStream().use { load(it) }
}

android {
    namespace = "io.github.snapperx"
    compileSdk = rootProject.extra["snapperx.compileSdk"] as Int

    defaultConfig {
        applicationId = rootProject.extra["snapperx.applicationId"] as String
        minSdk = rootProject.extra["snapperx.minSdk"] as Int
        targetSdk = rootProject.extra["snapperx.targetSdk"] as Int
        versionCode = 2
        versionName = "1.0"
    }

    signingConfigs {
        if (releaseKeystoreFile.isFile) {
            create("release") {
                storeFile = rootProject.file(requireNotNull(releaseKeystore.getProperty("storeFile")))
                storePassword = requireNotNull(releaseKeystore.getProperty("storePassword"))
                keyAlias = requireNotNull(releaseKeystore.getProperty("keyAlias"))
                keyPassword = requireNotNull(releaseKeystore.getProperty("keyPassword"))
            }
        }
    }

    buildTypes {
        release {
            if (releaseKeystoreFile.isFile) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false // TODO: enable R8 once Hook reflection keep-rules are written (§55)
            // Keep the user-provided launcher PNG byte-for-byte instead of letting AAPT2 crunch it.
            isCrunchPngs = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    // --- Xposed: modern libxposed API. api = compileOnly (provided by LSPosed at runtime), service = runtime helper.
    compileOnly(libs.libxposed.api)
    implementation(libs.libxposed.service)

    // --- Hook stack (in-process; no IPC / no session state machine in the MVP) ---
    implementation(project(":hook-api"))
    implementation(project(":hook-xiaomi"))
    implementation(project(":compatibility"))

    // --- Features: both are THIN in-process clients of Xiaomi's own services (no bundled native OCR) ---
    implementation(project(":feature-ocr"))        // Xiaomi native OCR via IVisionService
    implementation(project(":feature-translate"))  // launch Xiaomi native translation card

    // --- Settings UI: MIUIx Compose. UI-only preferences stay app-private. ---
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.miuix)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.timber)

    testImplementation(libs.junit4)
}
