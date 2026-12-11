package top.onering.hyperfingerprint.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.onering.hyperfingerprint.config.PROJECT_URL
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter

@Composable
internal fun FingerprintLicenses(
    active: Boolean,
    bottomClearance: Dp,
    onOpenLink: (String) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(active, onBack = onBack)

    Column(Modifier.fillMaxSize().displayCutoutPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        SmallTopAppBar(
            title = "开源许可",
            navigationIcon = {
                IconButton(onClick = onBack, enabled = active) {
                    Icon(rememberSymbolPainter(MiuixIcons.Symbol.Back), contentDescription = "返回")
                }
            },
        )
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = bottomClearance + 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                ArrowPreference(
                    title = "澎湃指纹",
                    summary = "GPL-3.0-only",
                    onClick = { onOpenLink("$PROJECT_URL/blob/main/LICENSE") },
                    enabled = active,
                )
            }
            Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                ArrowPreference(
                    title = "Apache License 2.0",
                    summary = "Miuix、libxposed、AndroidX、Kotlin 及协程库",
                    onClick = { onOpenLink("https://www.apache.org/licenses/LICENSE-2.0") },
                    enabled = active,
                )
            }
        }
    }
}
