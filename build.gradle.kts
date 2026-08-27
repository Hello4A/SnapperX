// Root build script. Plugins are declared here (apply false) and applied per-module.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.ksp) apply false
}

// Shared constants for all modules (kept here to avoid duplication in module scripts).
extra["snapperx.compileSdk"] = 36
extra["snapperx.minSdk"] = 26          // OCR (ONNX Runtime / ppocr-android) requires 26+
extra["snapperx.targetSdk"] = 36
extra["snapperx.applicationId"] = "io.github.snapperx"
