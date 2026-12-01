pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // libxposed API/service and historical tooling coordinates resolve from these repositories.
        maven("https://api.xposed.info/")            // legacy mirror (optional)
        maven("https://jitpack.io")
    }
}

rootProject.name = "SnapperX"

// In-process MVP module map (see docs/ARCHITECTURE.md). We hook Xiaomi's own region-screenshot UI in
// place — no separate app process, no HardwareBuffer IPC, no bundled native OCR. Deferred Snapper-3
// actions (Pin/Annotation/Export) and the old move-product modules (ipc/core-session/ppocr-sdk/
// hook-bridge) were removed in the 2026-08-27 reorg; see docs/TASKS.md "已裁剪".
include(
    ":app",              // Xposed entry + orchestration + Settings UI
    ":hook-api",         // libxposed-free seam (HookHost / HookPoints / adapter contract)
    ":hook-xiaomi",      // HyperOS adapter: H4 crop capture (OCR source) + ActionBar button injection
    ":feature-ocr",      // in-process Xiaomi native OCR client (IVisionService) — NO bundled native libs
    ":feature-translate",// launcher for Xiaomi's native translation card (verified Intent)
    ":compatibility",    // circuit breaker + version detection
)
