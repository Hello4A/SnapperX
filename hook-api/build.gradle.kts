plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "io.github.snapperx.hook.api"
    compileSdk = rootProject.extra["snapperx.compileSdk"] as Int
    defaultConfig {
        minSdk = rootProject.extra["snapperx.minSdk"] as Int
        testInstrumentationRunner = "io.github.snapperx.hook.api.ForegroundTestRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    // Pure abstractions. No Xposed, no Android UI, no third-party runtime deps on purpose.
    androidTestImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
