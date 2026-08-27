plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "io.github.snapperx.feature.ocr"
    compileSdk = rootProject.extra["snapperx.compileSdk"] as Int
    defaultConfig { minSdk = rootProject.extra["snapperx.minSdk"] as Int }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    // MVP OCR = Xiaomi's OWN native OCR (IVisionService), invoked in-process via reflection on the host's
    // classes. The heavy native code (ONNX/OpenCV) lives in com.xiaomi.aicr, a SEPARATE process — a native
    // crash there cannot take down our host. So there is NO bundled OCR engine, NO :ocr worker process, and
    // NO :ipc image marshalling here (removed in the 2026-08-27 reorg).
    implementation(libs.kotlinx.coroutines.android) // bindService is async; recognize() exposes a suspend API
    implementation(libs.timber)
}
