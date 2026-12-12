package top.onering.hyperfingerprint.ui

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.onering.hyperfingerprint.BuildConfig
import top.onering.hyperfingerprint.R
import top.onering.hyperfingerprint.config.AUTHOR_URL
import top.onering.hyperfingerprint.config.ConfigurationLevel
import top.onering.hyperfingerprint.config.FingerprintConfig
import top.onering.hyperfingerprint.config.LATEST_RELEASE_URL
import top.onering.hyperfingerprint.config.PROJECT_URL
import top.onering.hyperfingerprint.config.ReleaseCheck
import top.onering.hyperfingerprint.config.checkForRelease
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun FingerprintSettings(
    config: FingerprintConfig,
    safeMode: Boolean,
    connected: Boolean,
    busy: Boolean,
    active: Boolean,
    bottomClearance: Dp,
    onChange: ((FingerprintConfig) -> FingerprintConfig) -> Unit,
    onSafeMode: (Boolean) -> Unit,
) {
    val enabled = connected && !busy
    val dark = isSystemInDarkTheme()
    val scheme = MiuixTheme.colorScheme
    val colors = CardDefaults.defaultColors(color = scheme.surfaceContainer.copy(alpha = 0.78f))
    val scroll = rememberScrollState()
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var showLicenses by rememberSaveable { mutableStateOf(false) }
    var updateRequest by remember { mutableIntStateOf(0) }
    var release by remember { mutableStateOf<ReleaseCheck>(ReleaseCheck.Checking) }

    LaunchedEffect(active, updateRequest) {
        if (active) {
            release = ReleaseCheck.Checking
            release = checkForRelease()
        }
    }

    fun openLink(url: String) {
        try {
            uriHandler.openUri(url)
        } catch (_: IllegalArgumentException) {
            Toast.makeText(context, "无法打开链接", Toast.LENGTH_SHORT).show()
        }
    }

    SlidingPages(
        selected = showLicenses,
        order = { if (it) 1 else 0 },
        label = "Settings page",
    ) { licenses ->
        if (licenses) {
            FingerprintLicenses(
                active = active && showLicenses,
                bottomClearance = bottomClearance,
                onOpenLink = ::openLink,
                onBack = { showLicenses = false },
            )
            return@SlidingPages
        }

        MiuixSettingsBackground(dark, active && !showLicenses) { backdrop ->
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxSize()
                    .displayCutoutPadding().statusBarsPadding()
                    .verticalScroll(scroll)
                    .padding(start = 20.dp, end = 20.dp, bottom = bottomClearance + 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 58.dp, bottom = 34.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(
                        painterResource(R.drawable.ic_fingerprint),
                        contentDescription = null,
                        modifier = Modifier.size(78.dp).clip(RoundedCornerShape(22.dp)),
                    )
                    Text(
                        stringResource(R.string.app_name),
                        modifier = Modifier.padding(top = 16.dp).semantics { heading() }
                            .then(settingsTitleTint(backdrop, dark)),
                        fontSize = 32.sp,
                        lineHeight = 40.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (dark) Color(0xFFC2E5FF) else Color(0xFF172554),
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        modifier = Modifier.padding(top = 4.dp),
                        style = MiuixTheme.textStyles.body2,
                        color = scheme.onSurfaceVariantSummary,
                        textAlign = TextAlign.Center,
                    )
                }
                Card(Modifier.fillMaxWidth(), colors = colors, insideMargin = PaddingValues(0.dp)) {
                    SwitchPreference(
                        config.enabled, { value -> onChange { it.copy(enabled = value) } },
                        title = "总开关",
                        enabled = enabled,
                    )
                    SwitchPreference(
                        safeMode, onSafeMode,
                        title = "安全模式",
                        summary = "暂停本模块的指纹替换和动效。系统界面连续崩溃 3 次后自动开启。",
                        enabled = enabled,
                    )
                }
                Card(Modifier.fillMaxWidth(), colors = colors, insideMargin = PaddingValues(0.dp)) {
                    OverlayDropdownPreference(
                        title = "配置复杂度",
                        entry = DropdownEntry(
                            items = ConfigurationLevel.entries.map { level ->
                                DropdownItem(
                                    text = level.title,
                                    summary = level.description,
                                    selected = level == config.level,
                                    onClick = { if (level != config.level) onChange { it.copy(level = level) } },
                                )
                            },
                        ),
                        enabled = enabled,
                    )
                }
                if (!connected) {
                    Text("连接 LSPosed 后可以切换", style = MiuixTheme.textStyles.body2, color = scheme.onSurface)
                }
                Card(Modifier.fillMaxWidth(), colors = colors, insideMargin = PaddingValues(0.dp)) {
                    ArrowPreference(
                        title = "作者",
                        startAction = {
                            Image(
                                painterResource(R.drawable.ic_author_avatar),
                                contentDescription = null,
                                modifier = Modifier.size(40.dp).clip(CircleShape),
                            )
                        },
                        endActions = { SettingsRowValue("OneRingR") },
                        onClick = { openLink(AUTHOR_URL) },
                    )
                    ArrowPreference(
                        title = "项目链接",
                        endActions = { SettingsRowValue("GitHub") },
                        onClick = { openLink(PROJECT_URL) },
                    )
                }
                Card(Modifier.fillMaxWidth(), colors = colors, insideMargin = PaddingValues(0.dp)) {
                    val current = release
                    val status = when (current) {
                        ReleaseCheck.Checking -> "正在检查"
                        ReleaseCheck.UpToDate -> "已是最新版本"
                        ReleaseCheck.Unavailable -> "检查失败，点按重试"
                        is ReleaseCheck.Available -> "有更新 v${current.version}"
                    }
                    ArrowPreference(
                        title = "检查更新",
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        endActions = { SettingsRowValue(status, highlighted = current is ReleaseCheck.Available) },
                        onClick = when (current) {
                            ReleaseCheck.Checking -> null
                            is ReleaseCheck.Available -> { { openLink(LATEST_RELEASE_URL) } }
                            else -> { { updateRequest++ } }
                        },
                    )
                }
                Card(Modifier.fillMaxWidth(), colors = colors, insideMargin = PaddingValues(0.dp)) {
                    ArrowPreference(
                        title = "开源许可",
                        endActions = { SettingsRowValue("GPL-3.0-only") },
                        onClick = { showLicenses = true },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsRowValue(value: String, highlighted: Boolean = false) {
    val scheme = MiuixTheme.colorScheme
    Text(
        value,
        style = MiuixTheme.textStyles.body2,
        color = if (highlighted) scheme.primary else scheme.onSurfaceVariantSummary,
    )
}

private val ConfigurationLevel.description: String
    get() = when (this) {
        ConfigurationLevel.SIMPLE -> "仅简单指纹配置"
        ConfigurationLevel.STANDARD -> "更多指纹配置与简单指纹动画配置"
        ConfigurationLevel.DETAILED -> "全部指纹与指纹动画配置"
    }
