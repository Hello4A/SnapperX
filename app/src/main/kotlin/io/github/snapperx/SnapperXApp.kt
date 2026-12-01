package io.github.snapperx

import android.app.Application
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import timber.log.Timber
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Application entry for the Settings/console app process (NOT the Xposed host process).
 *
 * Declared as `android:name=".SnapperXApp"` in the manifest, so it is instantiated on every start of
 * the app's own process. It MUST be a real [Application] — anything else fails to cast and crashes the
 * process before any UI appears.
 *
 * Keep init dependency-light. NEVER log user pixels / OCR text / translation content (AGENTS.md).
 */
class SnapperXApp : Application(), XposedServiceHelper.OnServiceListener {

    interface ServiceStateListener {
        fun onServiceStateChanged(service: XposedService?)
    }

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        XposedServiceHelper.registerListener(this)
        Timber.tag(TAG).i("SnapperX app process started (v%s)", BuildConfig.VERSION_NAME)
    }

    override fun onServiceBind(service: XposedService) {
        xposedService = service
        notifyServiceStateChanged(service)
    }

    override fun onServiceDied(service: XposedService) {
        if (xposedService === service) {
            xposedService = null
            notifyServiceStateChanged(null)
        }
    }

    private fun notifyServiceStateChanged(service: XposedService?) {
        serviceStateListeners.forEach { listener ->
            if (serviceStateListeners.contains(listener)) {
                listener.onServiceStateChanged(service)
            }
        }
    }

    companion object {
        const val TAG = "SnapperX"

        @Volatile
        var xposedService: XposedService? = null
            private set

        private val serviceStateListeners = CopyOnWriteArraySet<ServiceStateListener>()

        fun addServiceStateListener(listener: ServiceStateListener, notifyImmediately: Boolean = true) {
            serviceStateListeners.add(listener)
            if (notifyImmediately && serviceStateListeners.contains(listener)) {
                listener.onServiceStateChanged(xposedService)
            }
        }

        fun removeServiceStateListener(listener: ServiceStateListener) {
            serviceStateListeners.remove(listener)
        }
    }
}
