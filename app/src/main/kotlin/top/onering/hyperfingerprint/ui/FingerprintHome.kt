package top.onering.hyperfingerprint.ui

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.onering.hyperfingerprint.BuildConfig
import top.onering.hyperfingerprint.R
import top.onering.hyperfingerprint.config.ProfileState
import top.onering.hyperfingerprint.config.RootResult
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Key
import top.yukonga.miuix.kmp.icon.symbol.PhoneIcon
import top.yukonga.miuix.kmp.icon.symbol.Power
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.SecurityStatus
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.icon.symbol.SystemUpdate
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun FingerprintHome(
    state: ProfileState,
    checkingConnection: Boolean,
    rootResult: RootResult?,
    checkingRoot: Boolean,
    onCheckRoot: () -> Unit,
    onRestartSystemUi: () -> Unit,
) {
    val config = state.config
    val masterDisabled = state.connected && !config.enabled
    val safeModeEnabled = state.connected && state.safeMode
    val warningTextColor = if (isSystemInDarkTheme()) Color(0xFFFF9592) else Color(0xFFCE2C31)
    val summaryColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val pauseReason = when {
        masterDisabled && safeModeEnabled -> "总开关已关闭，安全模式已开启"
        masterDisabled -> "总开关已关闭"
        safeModeEnabled -> "安全模式已开启"
        else -> null
    }
    var confirmRestart by rememberSaveable { mutableStateOf(false) }

    val unavailable = "连接后查看"

    Row(
        Modifier.fillMaxWidth().padding(start = 6.dp, top = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.app_name),
            modifier = Modifier.weight(1f).semantics { heading() },
            color = MiuixTheme.colorScheme.onSurface,
            fontSize = 32.sp,
            fontWeight = FontWeight.SemiBold,
        )
        IconButton(
            minWidth = 48.dp,
            minHeight = 48.dp,
            enabled = !checkingRoot,
            onClick = { confirmRestart = true },
        ) {
            val scheme = MiuixTheme.colorScheme
            Icon(
                painter = rememberSymbolPainter(MiuixIcons.Symbol.Refresh),
                contentDescription = "重启系统界面",
                tint = if (checkingRoot) scheme.disabledOnSecondaryVariant else scheme.onSurface,
            )
        }
    }
    OverlayDialog(
        show = confirmRestart,
        title = "重启系统界面？",
        onDismissRequest = { confirmRestart = false },
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextButton("取消", onClick = { confirmRestart = false }, modifier = Modifier.weight(1f))
            TextButton(
                "重启",
                onClick = {
                    confirmRestart = false
                    onRestartSystemUi()
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
    ConnectionCard(state.connected, checkingConnection, pauseReason)
    Card(Modifier.fillMaxWidth()) {
        ArrowPreference(
            title = "Root 权限",
            summary = when {
                checkingRoot -> "正在检查"
                else -> when (rootResult) {
                    null -> "点按检查或授权"
                    RootResult.GRANTED, RootResult.RESTART_FAILED -> "已授权"
                    RootResult.REQUIRED -> "未授权"
                    RootResult.TIMED_OUT -> "授权检查超时"
                }
            },
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            startAction = { Icon(rememberSymbolPainter(MiuixIcons.Symbol.Key), null) },
            enabled = !checkingRoot,
            onClick = onCheckRoot,
        )
        BasicComponent(
            title = "总开关",
            summary = if (state.connected) toggleStatus(config.enabled) else unavailable,
            summaryColor = BasicComponentDefaults.summaryColor(color = if (masterDisabled) warningTextColor else summaryColor),
            startAction = { Icon(rememberSymbolPainter(MiuixIcons.Symbol.Power), null) },
        )
        BasicComponent(
            title = "配置复杂度",
            summary = if (state.connected) config.level.title else unavailable,
            startAction = { Icon(rememberSymbolPainter(MiuixIcons.Symbol.Settings), null) },
        )
        BasicComponent(
            title = "安全模式",
            summary = if (state.connected) toggleStatus(state.safeMode) else unavailable,
            summaryColor = BasicComponentDefaults.summaryColor(color = if (safeModeEnabled) warningTextColor else summaryColor),
            startAction = { Icon(rememberSymbolPainter(MiuixIcons.Symbol.SecurityStatus), null) },
        )
    }
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            DeviceInfo("设备型号", "${Build.MODEL} (${Build.DEVICE})") {
                Icon(rememberSymbolPainter(MiuixIcons.Symbol.PhoneIcon), null)
            }
            DeviceInfo("系统版本", Build.VERSION.INCREMENTAL) {
                Icon(rememberSymbolPainter(MiuixIcons.Symbol.SystemUpdate), null)
            }
            DeviceInfo("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})") {
                Icon(rememberSymbolPainter(MiuixIcons.Symbol.Info), null)
            }
        }
    }
}

private fun toggleStatus(enabled: Boolean): String = if (enabled) "已开启" else "已关闭"

@Composable
private fun ConnectionCard(connected: Boolean, checking: Boolean, pauseReason: String?) {
    val dark = isSystemInDarkTheme()
    val scheme = MiuixTheme.colorScheme
    val (title, background, accent) = when {
        pauseReason != null -> Triple(
            "LSPosed 已连接",
            if (dark) Color(0xFF302008) else Color(0xFFFFF7C2),
            if (dark) Color(0xFFFFCA16) else Color(0xFFAB6400),
        )
        connected -> Triple(
            "LSPosed 已连接",
            if (dark) Color(0xFF132D21) else Color(0xFFE6F6EB),
            if (dark) Color(0xFF3DD68C) else Color(0xFF30A46C),
        )
        checking -> Triple("正在连接 LSPosed", scheme.surfaceContainer, scheme.onSurfaceVariantSummary)
        else -> Triple(
            "LSPosed 未连接",
            if (dark) Color(0xFF3B1219) else Color(0xFFFEEBEC),
            if (dark) Color(0xFFFF9592) else Color(0xFFE5484D),
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        colors = CardDefaults.defaultColors(color = background, contentColor = scheme.onSurface),
    ) {
        Box(Modifier.fillMaxWidth().heightIn(min = 110.dp)) {
            if (!checking || connected) {
                ConnectionMark(connected, pauseReason != null, accent, Modifier.matchParentSize())
            }
            Column(
                Modifier.align(Alignment.CenterStart).padding(
                    start = 18.dp,
                    end = if (checking && !connected) 18.dp else 82.dp,
                    top = 18.dp,
                    bottom = 18.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(title, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                if (pauseReason != null) {
                    Text("$pauseReason。\n指纹自定义已暂停。", fontSize = 14.sp)
                }
                Text("模块版本 ${BuildConfig.VERSION_NAME}", fontSize = 14.sp)
                Text("构建时间 ${BuildConfig.BUILD_TIME}", fontSize = 14.sp)
                if (!checking && !connected) {
                    Text("在 LSPosed 启用模块\n作用域选择「系统界面」", fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
private fun ConnectionMark(connected: Boolean, showInfo: Boolean, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val center = Offset(size.width - 29.dp.toPx(), size.height - 24.dp.toPx())
        val stroke = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawCircle(color, radius = 41.dp.toPx(), center = center, style = stroke)
        if (showInfo) {
            drawCircle(color, radius = 4.5.dp.toPx(), center = center - Offset(0f, 16.dp.toPx()))
            drawLine(
                color,
                start = center - Offset(0f, 1.dp.toPx()),
                end = center + Offset(0f, 16.dp.toPx()),
                strokeWidth = stroke.width,
                cap = stroke.cap,
            )
        } else {
            val mark = Path().apply {
                if (connected) {
                    moveTo(center.x - 20.dp.toPx(), center.y + 4.dp.toPx())
                    lineTo(center.x - 8.dp.toPx(), center.y + 16.dp.toPx())
                    lineTo(center.x + 20.dp.toPx(), center.y - 13.dp.toPx())
                } else {
                    val reach = 15.dp.toPx()
                    moveTo(center.x - reach, center.y - reach)
                    lineTo(center.x + reach, center.y + reach)
                    moveTo(center.x - reach, center.y + reach)
                    lineTo(center.x + reach, center.y - reach)
                }
            }
            drawPath(mark, color, style = stroke)
        }
    }
}

@Composable
private fun DeviceInfo(title: String, detail: String, icon: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { icon() }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 16.sp)
            Text(detail, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = 14.sp)
        }
    }
}
