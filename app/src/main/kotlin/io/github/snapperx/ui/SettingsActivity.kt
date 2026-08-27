package io.github.snapperx.ui

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import io.github.snapperx.BuildConfig

/**
 * Minimal settings — the master switch. Deliberately plain Android Views (no Compose/Miuix) so opening
 * the launcher icon can never crash; the richer Compose surface is UI-001 (out of MVP scope).
 *
 * ── EDGE-TO-EDGE (targetSdk 36 on Android 16) ──
 * A15+ enforces edge-to-edge, and the DeviceDefault ActionBar (the black "SnapperX" title strip) is
 * drawn OVER our content at y=0. That buried the title/version/master-switch behind the strip so the
 * page looked like a plain help sheet with no toggle. Fix: hide the redundant ActionBar (we render our
 * own title), pad the root by the real system-bar insets, and wrap everything in a ScrollView so the
 * switch is always reachable regardless of inset quirks.
 *
 * ── THE CONTRACT WITH THE HOOK SIDE ──
 * The hook (`SnapperXModule`) reads this same preference, but from INSIDE the host process via
 * libxposed `getRemotePreferences("snapperx")`, which maps to this app's own
 * `shared_prefs/snapperx.xml`. So writing a normal [Context.getSharedPreferences] here is the correct
 * counterpart — the two names (`snapperx` / `hook_enabled`) MUST stay in sync with `SnapperXModule`.
 * Toggling takes effect after the scoped process (`com.miui.screenshot`) is restarted.
 */
class SettingsActivity : Activity() {

    private val prefs by lazy { getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Kill the redundant DeviceDefault ActionBar that overlaps our content on edge-to-edge A16.
        actionBar?.hide()
        // Light background => request dark status-bar icons so the clock/wifi stay visible.
        window.insetsController?.setSystemBarsAppearance(
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
        )

        val pad = (resources.displayMetrics.density * 20f).toInt()

        val title = TextView(this).apply {
            text = "SnapperX for HyperOS"
            textSize = 22f
        }
        val version = TextView(this).apply {
            text = "版本 ${BuildConfig.VERSION_NAME} (versionCode ${BuildConfig.VERSION_CODE})"
            textSize = 13f
        }

        val switchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val vpad = (resources.displayMetrics.density * 12f).toInt()
            setPadding(0, vpad, 0, vpad)
        }
        val switchLabel = TextView(this).apply {
            text = "启用 Hook（注入 OCR / 翻译键）"
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val masterSwitch = Switch(this).apply {
            isChecked = prefs.getBoolean(KEY_HOOK_ENABLED, true)
        }
        switchRow.addView(switchLabel)
        switchRow.addView(masterSwitch)

        val status = TextView(this).apply {
            textSize = 14f
            text = describe(masterSwitch.isChecked)
        }
        masterSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(KEY_HOOK_ENABLED, checked).commit()
            status.text = describe(checked)
        }

        val body = TextView(this).apply {
            textSize = 13f
            text = buildString {
                appendLine()
                appendLine("切换主开关后，需结束 com.miui.screenshot 进程（或在 LSPosed 里重新勾选）才生效。")
                appendLine()
                appendLine("功能：")
                appendLine("• 电源键+音量下键直接打开区域选框（替换原普通截图）")
                appendLine("• 区域选择后自动添加 OCR / 翻译键")
                appendLine()
                appendLine("启用步骤：")
                appendLine("1) LSPosed 管理器 → 模块 → 勾选「SnapperX for HyperOS」。")
                appendLine("2) 作用域仅勾选：com.miui.screenshot。")
                appendLine("3) 重启，或结束 com.miui.screenshot 进程。")
                appendLine()
                appendLine("任何 Hook 失败都会静默回落到系统原生截图（原生截图是永远的逃生通道）。")
            }
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(title)
            addView(version)
            addView(switchRow)
            addView(status)
            addView(body)
        }

        val root = ScrollView(this).apply { addView(content) }

        // Pad the content by real system-bar insets so nothing hides behind the status / nav bars.
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            content.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom)
            insets
        }

        setContentView(root)
    }

    private fun describe(enabled: Boolean): String = buildString {
        if (enabled) {
            append("已启用：注入 OCR / 翻译键 + 强制区域截图")
        } else {
            append("已停用：全程原生，不加键")
        }
        append("（重启作用域进程后生效）")
    }

    private companion object {
        // MUST match SnapperXModule (PREFS / KEY_HOOK_ENABLED): the hook reads these exact names remotely.
        const val PREFS = "snapperx"
        const val KEY_HOOK_ENABLED = "hook_enabled"
    }
}
