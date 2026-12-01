package io.github.snapperx.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import io.github.libxposed.service.XposedService
import io.github.snapperx.BuildConfig
import io.github.snapperx.SnapperXApp
import io.github.snapperx.compat.CompatibilityDetector
import io.github.snapperx.compat.CompatibilityStatus
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * SnapperX settings UI. The Compose layer only renders state; the master switch keeps using
 * libxposed Remote Preferences and still takes effect after com.miui.screenshot restarts.
 */
class SettingsActivity : ComponentActivity(), SnapperXApp.ServiceStateListener {

    private val legacyPrefs by lazy { getSharedPreferences(REMOTE_PREFS, Context.MODE_PRIVATE) }
    private val preferenceExecutor = Executors.newSingleThreadExecutor()
    private val connectionGeneration = AtomicInteger(0)

    @Volatile
    private var remotePrefs: SharedPreferences? = null
    private var lastConfirmedValue = true
    private var remoteUiState by mutableStateOf(RemoteUiState())
    private var currentPage by mutableStateOf(SettingsPage.HOME)
    private var uiPreferenceValues by mutableStateOf(UiPreferenceValues())
    private var compatibilityStatus by mutableStateOf<CompatibilityStatus?>(null)
    private lateinit var uiPreferences: UiPreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        uiPreferences = UiPreferences(this)
        uiPreferenceValues = uiPreferences.load()
        compatibilityStatus = CompatibilityDetector.detect(this)

        setContent {
            SnapperXSettingsApp(
                versionName = BuildConfig.VERSION_NAME,
                page = currentPage,
                remoteState = remoteUiState,
                compatibilityStatus = compatibilityStatus,
                preferences = uiPreferenceValues,
                onHookEnabledChange = ::persistSwitchValue,
                onOpenAppearance = { currentPage = SettingsPage.APPEARANCE },
                onBackToHome = { currentPage = SettingsPage.HOME },
                onThemeModeChange = ::setThemeMode,
                onPageScaleChange = ::setPageScale,
            )
        }
    }

    override fun onStart() {
        super.onStart()
        SnapperXApp.addServiceStateListener(this)
    }

    override fun onStop() {
        SnapperXApp.removeServiceStateListener(this)
        super.onStop()
    }

    override fun onDestroy() {
        connectionGeneration.incrementAndGet()
        preferenceExecutor.shutdown()
        super.onDestroy()
    }

    override fun onServiceStateChanged(service: XposedService?) {
        runOnUiThread { bindRemotePreferences(service) }
    }

    private fun setThemeMode(themeMode: ThemeMode) {
        if (uiPreferenceValues.themeMode == themeMode) return
        uiPreferenceValues = uiPreferenceValues.copy(themeMode = themeMode)
        uiPreferences.saveThemeMode(themeMode)
    }

    private fun setPageScale(pageScale: Float) {
        val normalized = normalizePageScale(pageScale)
        if (uiPreferenceValues.pageScale != normalized) {
            uiPreferenceValues = uiPreferenceValues.copy(pageScale = normalized)
            uiPreferences.savePageScale(normalized)
        }
    }

    private fun bindRemotePreferences(service: XposedService?) {
        if (isDestroyed) return
        val generation = connectionGeneration.incrementAndGet()
        remotePrefs = null
        remoteUiState = RemoteUiState(
            enabled = lastConfirmedValue,
            switchEnabled = false,
            status = if (service == null) {
                "未连接 LSPosed 服务，主开关暂不可修改"
            } else {
                "正在读取 LSPosed Remote Preferences…"
            },
            connection = if (service == null) ConnectionState.DISCONNECTED else ConnectionState.LOADING,
        )
        if (service == null) return

        preferenceExecutor.execute {
            val result = runCatching {
                val remote = service.getRemotePreferences(REMOTE_PREFS)
                migrateLegacyValueIfNeeded(remote)
                remote to remote.getBoolean(KEY_HOOK_ENABLED, true)
            }
            runOnUiThread {
                if (isDestroyed || generation != connectionGeneration.get()) return@runOnUiThread
                result.fold(
                    onSuccess = { (remote, enabled) ->
                        remotePrefs = remote
                        lastConfirmedValue = enabled
                        remoteUiState = RemoteUiState(
                            enabled = enabled,
                            switchEnabled = true,
                            status = describe(enabled),
                            connection = ConnectionState.CONNECTED,
                        )
                    },
                    onFailure = {
                        remotePrefs = null
                        remoteUiState = RemoteUiState(
                            enabled = lastConfirmedValue,
                            switchEnabled = false,
                            status = "读取 Remote Preferences 失败，Hook 保持默认开启",
                            connection = ConnectionState.ERROR,
                        )
                    },
                )
            }
        }
    }

    private fun migrateLegacyValueIfNeeded(remote: SharedPreferences) {
        if (remote.contains(KEY_HOOK_ENABLED) || !legacyPrefs.contains(KEY_HOOK_ENABLED)) return
        val legacyValue = legacyPrefs.getBoolean(KEY_HOOK_ENABLED, true)
        if (remote.edit().putBoolean(KEY_HOOK_ENABLED, legacyValue).commit()) {
            legacyPrefs.edit().remove(KEY_HOOK_ENABLED).commit()
        }
    }

    private fun persistSwitchValue(checked: Boolean) {
        val prefs = remotePrefs
        if (prefs == null) {
            remoteUiState = remoteUiState.copy(
                enabled = lastConfirmedValue,
                switchEnabled = false,
                status = "LSPosed 服务未连接，修改未保存",
                connection = ConnectionState.DISCONNECTED,
            )
            return
        }
        remoteUiState = remoteUiState.copy(
            enabled = checked,
            switchEnabled = false,
            status = describe(checked),
            connection = ConnectionState.CONNECTED,
        )
        preferenceExecutor.execute {
            val saved = runCatching {
                prefs.edit().putBoolean(KEY_HOOK_ENABLED, checked).commit()
            }.getOrDefault(false)
            runOnUiThread {
                if (isDestroyed || remotePrefs !== prefs) return@runOnUiThread
                if (saved) {
                    lastConfirmedValue = checked
                    remoteUiState = RemoteUiState(
                        enabled = checked,
                        switchEnabled = true,
                        status = describe(checked),
                        connection = ConnectionState.CONNECTED,
                    )
                } else {
                    remoteUiState = RemoteUiState(
                        enabled = lastConfirmedValue,
                        switchEnabled = true,
                        status = "保存失败，已恢复上一次确认值",
                        connection = ConnectionState.ERROR,
                    )
                }
            }
        }
    }

    private fun describe(enabled: Boolean): String = if (enabled) {
        "已启用，重启截图进程后加载区域截图与七键增强"
    } else {
        "已停用，重启截图进程后完全使用小米原生截图"
    }

    private companion object {
        // MUST match SnapperXModule. This is distinct from the app-private snapperx_ui preferences.
        const val REMOTE_PREFS = "snapperx"
        const val KEY_HOOK_ENABLED = "hook_enabled"
    }
}

internal enum class SettingsPage { HOME, APPEARANCE }

internal enum class ConnectionState { DISCONNECTED, LOADING, CONNECTED, ERROR }

internal data class RemoteUiState(
    val enabled: Boolean = true,
    val switchEnabled: Boolean = false,
    val status: String = "正在连接 LSPosed 服务…",
    val connection: ConnectionState = ConnectionState.LOADING,
)
