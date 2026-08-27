plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "io.github.snapperx.feature.translate"
    compileSdk = rootProject.extra["snapperx.compileSdk"] as Int
    defaultConfig { minSdk = rootProject.extra["snapperx.minSdk"] as Int }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    // MVP translation = launch Xiaomi's own native translation card (verified Intent contract). This is a
    // thin launcher: build an Intent + startActivity. No network, no serialization, no API key, no Overlay.
    // Third-party fallback providers (Edge/DeepL/OpenAI) are deferred — see docs/TASKS.md "已裁剪/延后".
    implementation(libs.timber)
}
