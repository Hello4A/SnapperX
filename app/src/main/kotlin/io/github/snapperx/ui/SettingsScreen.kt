package io.github.snapperx.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import io.github.snapperx.compat.CompatibilityStatus
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.extra.SuperArrow
import top.yukonga.miuix.kmp.extra.SuperDropdown
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import kotlin.math.roundToInt

@Composable
internal fun SnapperXSettingsApp(
    versionName: String,
    page: SettingsPage,
    remoteState: RemoteUiState,
    compatibilityStatus: CompatibilityStatus?,
    preferences: UiPreferenceValues,
    onHookEnabledChange: (Boolean) -> Unit,
    onOpenAppearance: () -> Unit,
    onBackToHome: () -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onPageScaleChange: (Float) -> Unit,
) {
    val darkTheme = when (preferences.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val systemDensity = LocalDensity.current
    val scaledDensity = remember(systemDensity, preferences.pageScale) {
        Density(systemDensity.density * preferences.pageScale, systemDensity.fontScale)
    }

    UpdateSystemBars(darkTheme)
    MiuixTheme(colors = if (darkTheme) darkColorScheme() else lightColorScheme()) {
        CompositionLocalProvider(LocalDensity provides scaledDensity) {
            when (page) {
                SettingsPage.HOME -> HomeScreen(
                    versionName = versionName,
                    remoteState = remoteState,
                    compatibilityStatus = compatibilityStatus,
                    onHookEnabledChange = onHookEnabledChange,
                    onOpenAppearance = onOpenAppearance,
                )

                SettingsPage.APPEARANCE -> AppearanceScreen(
                    preferences = preferences,
                    onBack = onBackToHome,
                    onThemeModeChange = onThemeModeChange,
                    onPageScaleChange = onPageScaleChange,
                )
            }
        }
    }
}

@Composable
private fun UpdateSystemBars(darkTheme: Boolean) {
    val activity = LocalActivity.current ?: return
    LaunchedEffect(activity, darkTheme) {
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
    }
}

@Composable
private fun HomeScreen(
    versionName: String,
    remoteState: RemoteUiState,
    compatibilityStatus: CompatibilityStatus?,
    onHookEnabledChange: (Boolean) -> Unit,
    onOpenAppearance: () -> Unit,
) {
    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "SnapperX",
            )
        },
        containerColor = MiuixTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.systemBars
            .union(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = 12.dp,
                    top = contentPadding.calculateTopPadding() + 8.dp,
                    end = 12.dp,
                    bottom = contentPadding.calculateBottomPadding() + 20.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HeaderCard(versionName, remoteState, compatibilityStatus)
            Card(modifier = Modifier.fillMaxWidth()) {
                SuperSwitch(
                    checked = remoteState.enabled,
                    onCheckedChange = onHookEnabledChange,
                    title = "启用 SnapperX",
                    summary = remoteState.status,
                    enabled = remoteState.switchEnabled,
                )
            }
            Column {
                SectionTitle("当前增强能力")
                Card(modifier = Modifier.fillMaxWidth()) { FeatureRows() }
            }
            Column {
                SectionTitle("启用说明")
                Card(modifier = Modifier.fillMaxWidth()) {
                    InfoBlock(
                        title = "LSPosed 作用域",
                        body = "只勾选 com.miui.screenshot。修改主开关后，需要结束该进程或重启设备才会生效。",
                    )
                }
            }
            Column {
                SectionTitle("设置")
                Card(modifier = Modifier.fillMaxWidth()) {
                    SuperArrow(
                        title = "界面与显示",
                        summary = "主题模式与页面缩放",
                        rightText = "设置",
                        onClick = onOpenAppearance,
                    )
                }
            }
        }
    }
}

@Composable
private fun HeaderCard(
    versionName: String,
    remoteState: RemoteUiState,
    compatibilityStatus: CompatibilityStatus?,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
            Text(
                text = "SnapperX for HyperOS",
                color = MiuixTheme.colorScheme.onBackground,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = "版本 $versionName",
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                fontSize = 13.sp,
            )
            compatibilityStatus?.let { status ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = buildString {
                        append(status.hyperOsVersion ?: "未识别 HyperOS")
                        append(" · 截图组件 ")
                        append(status.screenshotVersionCode.takeIf { it > 0 } ?: "未知")
                    },
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = status.summary,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    fontSize = 13.sp,
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .background(statusColor(remoteState.connection), androidx.compose.foundation.shape.CircleShape)
                        .padding(4.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = connectionLabel(remoteState.connection),
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
private fun FeatureRows() {
    Column {
        FEATURE_DESCRIPTIONS.forEach { (title, summary) -> InfoBlock(title, summary) }
    }
}

@Composable
private fun AppearanceScreen(
    preferences: UiPreferenceValues,
    onBack: () -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onPageScaleChange: (Float) -> Unit,
) {
    BackHandler(onBack = onBack)
    val sliderProgressState = remember(preferences.pageScale) {
        mutableFloatStateOf(preferences.pageScale)
    }
    val sliderProgress = sliderProgressState.floatValue
    val currentScaleChange by rememberUpdatedState(onPageScaleChange)
    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "界面与显示",
                navigationIcon = {
                    BackButton(onClick = onBack)
                },
            )
        },
        containerColor = MiuixTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.systemBars
            .union(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = 12.dp,
                    top = contentPadding.calculateTopPadding() + 8.dp,
                    end = 12.dp,
                    bottom = contentPadding.calculateBottomPadding() + 20.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column {
                SectionTitle("主题")
                Card(modifier = Modifier.fillMaxWidth()) {
                    SuperDropdown(
                        items = THEME_LABELS,
                        selectedIndex = preferences.themeMode.ordinal,
                        title = "主题模式",
                        onSelectedIndexChange = { index ->
                            ThemeMode.entries.getOrNull(index)?.let(onThemeModeChange)
                        },
                    )
                }
            }
            Column {
                SectionTitle("页面缩放")
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "界面大小",
                                color = MiuixTheme.colorScheme.onBackground,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "${(sliderProgress * 100).roundToInt()}%",
                                color = MiuixTheme.colorScheme.primary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Spacer(Modifier.height(18.dp))
                        Slider(
                            progress = sliderProgress,
                            onProgressChange = { sliderProgressState.floatValue = it },
                            minValue = MIN_PAGE_SCALE,
                            maxValue = MAX_PAGE_SCALE,
                            decimalPlaces = 2,
                            modifier = Modifier
                                .fillMaxWidth()
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        awaitFirstDown(
                                            requireUnconsumed = false,
                                            pass = PointerEventPass.Initial,
                                        )
                                        do {
                                            val event = awaitPointerEvent(PointerEventPass.Final)
                                        } while (event.changes.any { it.pressed })
                                        currentScaleChange(sliderProgressState.floatValue)
                                    }
                                },
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            PAGE_SCALE_KEY_POINTS.forEach { point ->
                                Text(
                                    text = "${(point * 100).toInt()}%",
                                    modifier = Modifier
                                        .clickable {
                                            sliderProgressState.floatValue = point
                                            onPageScaleChange(point)
                                        }
                                        .padding(horizontal = 4.dp, vertical = 3.dp),
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BackButton(onClick: () -> Unit) {
    val color = MiuixTheme.colorScheme.onBackground
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(44.dp)
            .semantics { contentDescription = "返回" },
    ) {
        Canvas(modifier = Modifier.size(22.dp)) {
            val strokeWidth = 2.2.dp.toPx()
            val tip = Offset(size.width * 0.25f, size.height * 0.5f)
            drawLine(
                color = color,
                start = Offset(size.width * 0.58f, size.height * 0.18f),
                end = tip,
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = tip,
                end = Offset(size.width * 0.58f, size.height * 0.82f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = tip,
                end = Offset(size.width * 0.82f, size.height * 0.5f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = 8.dp, bottom = 7.dp),
        color = MiuixTheme.colorScheme.primary,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun InfoBlock(title: String, body: String) {
    Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 13.dp)) {
        Text(
            text = title,
            color = MiuixTheme.colorScheme.onBackground,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = body,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
    }
}

private fun statusColor(state: ConnectionState): Color = when (state) {
    ConnectionState.CONNECTED -> Color(0xFF34C759)
    ConnectionState.LOADING -> Color(0xFFFF9F0A)
    ConnectionState.DISCONNECTED, ConnectionState.ERROR -> Color(0xFFFF453A)
}

private fun connectionLabel(state: ConnectionState): String = when (state) {
    ConnectionState.CONNECTED -> "LSPosed 服务已连接"
    ConnectionState.LOADING -> "正在连接并读取状态"
    ConnectionState.DISCONNECTED -> "LSPosed 服务未连接"
    ConnectionState.ERROR -> "LSPosed 服务状态异常"
}

private val THEME_LABELS = listOf("跟随系统", "浅色", "深色")

private val FEATURE_DESCRIPTIONS = listOf(
    "区域截图" to "电源键截图请求进入小米原生区域选择界面",
    "OCR 识别" to "复用小米原生 OCR 服务识别当前选区",
    "翻译" to "将选区内容交给小米原生翻译卡",
    "截图键" to "关闭区域界面后进入小米原生全屏截图流程",
)
