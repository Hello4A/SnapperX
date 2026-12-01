plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "io.github.snapperx.hook.xiaomi"
    compileSdk = rootProject.extra["snapperx.compileSdk"] as Int
    defaultConfig { minSdk = rootProject.extra["snapperx.minSdk"] as Int }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":hook-api"))
    implementation(project(":compatibility"))
    // The injected OCR/translate keys (H6) call straight into the two feature modules in-process. Both ship
    // in the same :app APK, so their classes are on the host classpath at runtime (no IPC, no extra process).
    implementation(project(":feature-ocr"))
    implementation(project(":feature-translate"))
    implementation(libs.kotlinx.coroutines.android) // key click handlers launch the suspend OCR call
    // No DexKit here: obfuscated symbols are resolved OFFLINE and shipped as a version-keyed profile
    // (src/main/resources/snapperx/hookprofile-*.properties). See HyperOS3Android16Adapter. DexKit is
    // reserved for the offline / app-process profile GENERATOR (RE-004), never the com.miui.screenshot host.
    compileOnly(libs.libxposed.api)      // Xposed API is provided by the framework at runtime
    implementation(libs.timber)
    testImplementation(libs.junit4)
}
