package top.onering.hyperfingerprint.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.onering.hyperfingerprint.BuildConfig
import top.onering.hyperfingerprint.R
import top.onering.hyperfingerprint.config.ConfigurationLevel
import top.onering.hyperfingerprint.config.FingerprintConfig
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun FingerprintSettings(
    config: FingerprintConfig,
    safeMode: Boolean,
    connected: Boolean,
    busy: Boolean,
    bottomClearance: Dp,
    onChange: ((FingerprintConfig) -> FingerprintConfig) -> Unit,
    onSafeMode: (Boolean) -> Unit,
) {
    val enabled = connected && !busy
    val dark = isSystemInDarkTheme()
    val scheme = MiuixTheme.colorScheme
    val surface = scheme.surface
    val violet = if (dark) Color(0xFF2F265F) else Color(0xFFDBD0FF)
    val blue = if (dark) Color(0xFF0D2847) else Color(0xFFC2E5FF)
    val colors = CardDefaults.defaultColors(color = scheme.surfaceContainer.copy(alpha = 0.84f))

    Box(
        Modifier.fillMaxSize().drawWithCache {
            val wash = Brush.linearGradient(
                0f to violet,
                0.46f to surface,
                1f to blue,
                start = Offset(size.width, 0f),
                end = Offset(0f, size.height),
            )
            onDrawBehind { drawRect(wash) }
        },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxSize()
                .displayCutoutPadding().statusBarsPadding()
                .verticalScroll(rememberScrollState())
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
                    modifier = Modifier.padding(top = 16.dp).semantics { heading() },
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
        }
    }
}

private val ConfigurationLevel.description: String
    get() = when (this) {
        ConfigurationLevel.SIMPLE -> "仅简单指纹配置"
        ConfigurationLevel.STANDARD -> "更多指纹配置与简单指纹动画配置"
        ConfigurationLevel.DETAILED -> "全部指纹与指纹动画配置"
    }
