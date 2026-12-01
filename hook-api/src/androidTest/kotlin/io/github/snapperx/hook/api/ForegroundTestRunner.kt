package io.github.snapperx.hook.api

import android.content.Intent
import android.os.Bundle
import androidx.test.runner.AndroidJUnitRunner

/**
 * Keeps instrumentation foreground on Xiaomi devices that otherwise reclaim a headless test
 * process before AndroidJUnitRunner can discover its tests. The activity is supplied by
 * androidx.test:core and is present only in the androidTest APK.
 */
class ForegroundTestRunner : AndroidJUnitRunner() {

    override fun onCreate(arguments: Bundle) {
        val foregroundIntent = Intent().apply {
            setClassName(
                targetContext,
                "androidx.test.core.app.InstrumentationActivityInvoker\$EmptyActivity",
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        targetContext.startActivity(foregroundIntent)
        super.onCreate(arguments)
    }
}
