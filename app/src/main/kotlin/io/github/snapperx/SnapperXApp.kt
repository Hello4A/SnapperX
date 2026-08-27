package io.github.snapperx

import android.app.Application
import timber.log.Timber

/**
 * Application entry for the Settings/console app process (NOT the Xposed host process).
 *
 * Declared as `android:name=".SnapperXApp"` in the manifest, so it is instantiated on every start of
 * the app's own process. It MUST be a real [Application] — anything else fails to cast and crashes the
 * process before any UI appears.
 *
 * Keep init dependency-light. NEVER log user pixels / OCR text / translation content (AGENTS.md).
 */
class SnapperXApp : Application() {

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        Timber.tag(TAG).i("SnapperX app process started (v%s)", BuildConfig.VERSION_NAME)
    }

    private companion object {
        const val TAG = "SnapperX"
    }
}
