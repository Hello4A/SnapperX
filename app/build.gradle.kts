plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "io.github.snapperx"
    compileSdk = rootProject.extra["snapperx.compileSdk"] as Int

    defaultConfig {
        applicationId = rootProject.extra["snapperx.applicationId"] as String
        minSdk = rootProject.extra["snapperx.minSdk"] as Int
        targetSdk = rootProject.extra["snapperx.targetSdk"] as Int
        versionCode = 1
        versionName = "0.1.0-alpha"
    }

    buildTypes {
        release {
            isMinifyEnabled = false // TODO: enable R8 once Hook reflection keep-rules are written (§55)
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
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

    // --- Settings UI (Compose; Miuix for HyperOS look — EXPERIMENTAL) ---
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.miuix)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.compose.ui.tooling.preview)

    implementation(libs.androidx.core.ktx)
    implementation(libs.timber)
}
