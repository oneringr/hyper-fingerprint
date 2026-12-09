package top.onering.hyperfingerprint.ui

import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.onering.hyperfingerprint.R
import top.onering.hyperfingerprint.config.Artwork
import top.onering.hyperfingerprint.config.ProfileState
import top.onering.hyperfingerprint.config.Scene
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Error1
import top.yukonga.miuix.kmp.icon.symbol.FingerprintFacePassword
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.PhoneIcon
import top.yukonga.miuix.kmp.icon.symbol.SystemUpdate
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun FingerprintHome(
    state: ProfileState,
    checkingConnection: Boolean,
    onScene: (Scene) -> Unit,
    onSettings: () -> Unit,
) {
    val context = LocalContext.current
    val version = remember(context) {
        context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            .versionName.orEmpty()
    }
    val config = state.config

    fun appearance(artwork: Artwork, enabled: Boolean): String = when {
        !state.connected -> "连接后查看"
        !enabled -> "已关闭"
        else -> artwork.type.title
    }

    Text(
        stringResource(R.string.app_name),
        modifier = Modifier.padding(start = 6.dp, top = 36.dp, bottom = 2.dp).semantics { heading() },
        color = MiuixTheme.colorScheme.onSurface,
        fontSize = 32.sp,
        fontWeight = FontWeight.SemiBold,
    )
    ConnectionCard(state.connected, checkingConnection, version)
    Card(Modifier.fillMaxWidth()) {
        ArrowPreference(
            title = "亮屏锁屏",
            summary = appearance(config.lockscreen, config.lockscreenEnabled),
            startAction = { HomeSceneIcon(R.drawable.ic_nav_light) },
            onClick = { onScene(Scene.LOCKSCREEN) },
        )
        ArrowPreference(
            title = "息屏显示",
            summary = appearance(config.alwaysOn, config.alwaysOnEnabled),
            startAction = { HomeSceneIcon(R.drawable.ic_nav_dark) },
            onClick = { onScene(Scene.ALWAYS_ON) },
        )
        ArrowPreference(
            title = "应用内指纹验证",
            summary = appearance(config.lockscreen, config.appPromptEnabled),
            startAction = { Icon(rememberSymbolPainter(MiuixIcons.Symbol.FingerprintFacePassword), null) },
            onClick = onSettings,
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

@Composable
private fun HomeSceneIcon(resource: Int) {
    Icon(ImageVector.vectorResource(resource), null)
}

@Composable
private fun ConnectionCard(connected: Boolean, checking: Boolean, version: String) {
    val dark = isSystemInDarkTheme()
    val scheme = MiuixTheme.colorScheme
    val (title, background, accent) = when {
        connected -> Triple(
            "LSPosed 已连接",
            if (dark) Color(0xFF132D21) else Color(0xFFE6F6EB),
            if (dark) Color(0xFF3DD68C) else Color(0xFF218358),
        )
        checking -> Triple("正在连接 LSPosed", scheme.surfaceContainer, scheme.onSurfaceVariantSummary)
        else -> Triple(
            "LSPosed 未连接",
            if (dark) Color(0xFF3B1219) else Color(0xFFFEEBEC),
            if (dark) Color(0xFFFF9592) else Color(0xFFCE2C31),
        )
    }
    val symbol = when {
        connected -> MiuixIcons.Symbol.Ok
        checking -> MiuixIcons.Symbol.FingerprintFacePassword
        else -> MiuixIcons.Symbol.Error1
    }

    Card(
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        insideMargin = PaddingValues(18.dp),
        colors = CardDefaults.defaultColors(color = background, contentColor = scheme.onSurface),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(title, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                Text("模块版本 $version", fontSize = 14.sp)
                if (!connected && !checking) {
                    Text("在 LSPosed 启用模块并勾选「系统界面」", fontSize = 14.sp)
                }
            }
            Box(
                Modifier.size(60.dp).border(2.dp, accent.copy(alpha = 0.30f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(rememberSymbolPainter(symbol), null, Modifier.size(32.dp), tint = accent)
            }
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
