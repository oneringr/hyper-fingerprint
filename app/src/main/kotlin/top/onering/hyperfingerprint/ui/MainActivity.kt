package top.onering.hyperfingerprint.ui

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.onering.hyperfingerprint.config.Artwork
import top.onering.hyperfingerprint.config.ArtworkType
import top.onering.hyperfingerprint.config.FingerprintApplication
import top.onering.hyperfingerprint.config.FingerprintConfig
import top.onering.hyperfingerprint.config.ProfileStore
import top.onering.hyperfingerprint.config.Scene
import top.onering.hyperfingerprint.config.prepareArtwork
import top.onering.hyperfingerprint.config.readArtworkBytes
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = (application as FingerprintApplication).profiles
        setContent { FingerprintTheme { FingerprintEditor(store) } }
    }
}

internal data class Draft(val artwork: Artwork, val staged: ByteArray? = null)

@Composable
private fun FingerprintTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val controller = remember(dark) {
        ThemeController(
            colorSchemeMode = if (dark) ColorSchemeMode.Dark else ColorSchemeMode.Light,
            lightColors = lightColorScheme(primary = Color(0xFF2870BD), onPrimary = Color.White),
            darkColors = darkColorScheme(primary = Color(0xFF70B8FF), onPrimary = Color(0xFF0D1520)),
        )
    }
    MiuixTheme(controller = controller, content = content)
}

@Composable
private fun FingerprintEditor(store: ProfileStore) {
    val state by store.state.collectAsState()
    val scopes = rememberCoroutineScope()
    val context = LocalContext.current
    val drafts = remember { mutableStateMapOf<Scene, Draft>() }
    var scene by rememberSaveable { mutableStateOf(Scene.LOCKSCREEN) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var pickingScene by rememberSaveable { mutableStateOf(Scene.LOCKSCREEN) }
    var pickingType by rememberSaveable { mutableStateOf(ArtworkType.IMAGE) }
    val applied = state.config.artwork(scene)
    val draft = drafts[scene] ?: Draft(applied)
    val other = if (scene == Scene.LOCKSCREEN) Scene.ALWAYS_ON else Scene.LOCKSCREEN

    fun notice(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    fun submit(error: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scopes.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice(error)
            } finally {
                busy = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val target = pickingScene
        val type = pickingType
        val previous = drafts[target] ?: Draft(state.config.artwork(target))
        val newArtwork = previous.artwork.copy(type = type, asset = null)
        submit("无法读取素材，请检查格式和大小") {
            val bytes = withContext(Dispatchers.IO) {
                val content = checkNotNull(context.contentResolver.openInputStream(uri))
                    .use { it.readArtworkBytes() }
                prepareArtwork(newArtwork, content)
                content
            }
            drafts[target] = Draft(newArtwork, bytes)
        }
    }

    BackHandler(settingsOpen) { settingsOpen = false }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Column(
                Modifier.fillMaxWidth().statusBarsPadding().displayCutoutPadding()
                    .padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (settingsOpen) "设置" else "澎湃指纹", fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
                    TextButton(
                        if (settingsOpen) "返回" else "设置",
                        onClick = { settingsOpen = !settingsOpen },
                        minHeight = 48.dp,
                    )
                }
                if (!settingsOpen) {
                    Segmented(
                        items = Scene.entries,
                        selected = scene,
                        label = { it.title },
                        onSelect = { if (!busy) scene = it },
                    )
                }
            }
        },
        bottomBar = {
            if (!settingsOpen) {
                Column(
                    Modifier.fillMaxWidth().background(MiuixTheme.colorScheme.surface)
                        .navigationBarsPadding().imePadding().padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!state.connected) {
                        Text(
                            "请在 LSPosed 启用模块并勾选「系统界面」",
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    TextButton(
                        "应用到${scene.title}",
                        onClick = {
                            val target = scene
                            submit("保存失败，请检查 LSPosed 连接") {
                                store.save(target, draft.artwork, draft.staged)
                                drafts.remove(target)
                                notice("已应用到${target.title}")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = state.connected && !busy && (draft.staged != null || draft.artwork.isReady) &&
                            (draft.staged != null || draft.artwork != applied),
                        minHeight = 50.dp,
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).displayCutoutPadding()
                .verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (settingsOpen) {
                FingerprintSwitches(
                    state.config,
                    connected = state.connected,
                    busy = busy,
                    onChange = { change -> submit("无法保存开关") { store.updateSwitches(change) } },
                )
            } else {
                ArtworkPreview(draft, scene, store, state.connected)
                Segmented(
                    items = listOf(ArtworkType.MOTION, ArtworkType.IMAGE, ArtworkType.TEXT),
                    selected = draft.artwork.type,
                    label = { it.title },
                    onSelect = { type ->
                        if (!busy && type != draft.artwork.type) {
                            drafts[scene] = Draft(draft.artwork.copy(type = type, asset = null))
                        }
                    },
                )
                val contentEdit: (Artwork) -> Unit = { drafts[scene] = draft.copy(artwork = it) }
                ArtworkControls(
                    draft,
                    enabled = !busy,
                    onEdit = contentEdit,
                    onPick = {
                        pickingScene = scene
                        pickingType = draft.artwork.type
                        picker.launch(
                            if (pickingType == ArtworkType.MOTION) arrayOf("image/gif", "image/webp")
                            else arrayOf("image/png", "image/jpeg", "image/webp"),
                        )
                    },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(
                        "同步到${other.title}",
                        onClick = {
                            submit("无法同步素材") {
                                val bytes = draft.staged ?: draft.artwork.asset?.let { store.readAsset(it) }
                                drafts[other] = Draft(draft.artwork.copy(asset = null), bytes)
                                scene = other
                                notice("已复制，点应用生效")
                            }
                        },
                        modifier = Modifier.weight(1f),
                        minHeight = 48.dp,
                        enabled = !busy && (draft.staged != null || draft.artwork.isReady) &&
                            draft.artwork.type != ArtworkType.SYSTEM,
                    )
                    TextButton(
                        "恢复默认",
                        onClick = {
                            val target = scene
                            submit("无法恢复默认样式") {
                                if (applied.type != ArtworkType.SYSTEM) store.save(target, Artwork(), null)
                                drafts.remove(target)
                                notice("已恢复系统图标")
                            }
                        },
                        modifier = Modifier.weight(1f),
                        minHeight = 48.dp,
                        enabled = !busy && (draft.artwork.type != ArtworkType.SYSTEM || applied.type != ArtworkType.SYSTEM),
                    )
                }
            }
        }
    }
}

@Composable
private fun ArtworkControls(
    draft: Draft,
    enabled: Boolean,
    onEdit: (Artwork) -> Unit,
    onPick: () -> Unit,
) {
    val artwork = draft.artwork
    if (artwork.type == ArtworkType.SYSTEM) return
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(MiuixTheme.colorScheme.surfaceContainer).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (artwork.type == ArtworkType.TEXT) {
            TextField(
                value = artwork.text, label = "指纹提示文字", enabled = enabled, singleLine = true,
                onValueChange = {
                    val line = it.replace('\n', ' ').replace('\r', ' ')
                    val count = line.codePointCount(0, line.length).coerceAtMost(Artwork.MAX_TEXT)
                    onEdit(artwork.copy(text = line.substring(0, line.offsetByCodePoints(0, count))))
                },
                modifier = Modifier.fillMaxWidth(),
                useLabelAsPlaceholder = true,
            )
            SizeControl("字号", "${artwork.fontSize} sp", artwork.fontSize, Artwork.FONT_RANGE, enabled) {
                onEdit(artwork.copy(fontSize = it))
            }
            Text("文字颜色", fontSize = 14.sp)
            Palette(artwork.color, enabled) { onEdit(artwork.copy(color = it)) }
        } else {
            TextButton(
                if (draft.staged != null || artwork.asset != null) "更换${artwork.type.title}" else "选择${artwork.type.title}",
                onClick = onPick,
                enabled = enabled,
                minHeight = 48.dp,
                modifier = Modifier.fillMaxWidth(),
            )
            SizeControl("图标大小", "${artwork.scale}%", artwork.scale, Artwork.SCALE_RANGE, enabled) {
                onEdit(artwork.copy(scale = it))
            }
        }
    }
}

@Composable
private fun SizeControl(
    label: String,
    valueLabel: String,
    value: Int,
    range: IntRange,
    enabled: Boolean,
    onChange: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 14.sp)
        Text(valueLabel, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
    Slider(
        value = value.toFloat(),
        onValueChange = { onChange(it.roundToInt()) },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        enabled = enabled,
        valueRange = range.first.toFloat()..range.last.toFloat(),
        height = 48.dp,
    )
}

@Composable
private fun <T> Segmented(items: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp))
            .background(MiuixTheme.colorScheme.surfaceContainer).padding(4.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (item in items) {
            val active = item == selected
            val fill by animateColorAsState(
                if (active) MiuixTheme.colorScheme.primary else Color.Transparent,
                animationSpec = tween(150),
            )
            Box(
                Modifier.weight(1f).heightIn(min = 46.dp).clip(RoundedCornerShape(13.dp))
                    .background(fill).selectable(active, role = Role.Tab, onClick = { onSelect(item) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label(item), fontSize = 16.sp,
                    color = if (active) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun Palette(selected: Int, enabled: Boolean, onColor: (Int) -> Unit) {
    val colors = listOf(
        "白色" to 0xFFFFFFFF.toInt(), "黑色" to 0xFF14171F.toInt(), "蓝色" to 0xFF86C9FF.toInt(),
        "青色" to 0xFF76E2CD.toInt(), "黄色" to 0xFFFFD276.toInt(), "粉色" to 0xFFFCA9CA.toInt(),
    )
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.SpaceBetween) {
        for ((label, color) in colors) {
            val active = selected == color
            Box(
                Modifier.size(44.dp).clip(CircleShape)
                    .selectable(active, enabled = enabled, role = Role.RadioButton, onClick = { onColor(color) })
                    .semantics { contentDescription = label }
                    .border(2.dp, if (active) MiuixTheme.colorScheme.primary else Color.Transparent, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(30.dp).background(Color(color), CircleShape))
            }
        }
    }
}

@Composable
private fun FingerprintSwitches(
    config: FingerprintConfig,
    connected: Boolean,
    busy: Boolean,
    onChange: ((FingerprintConfig) -> FingerprintConfig) -> Unit,
) {
    val enabled = connected && !busy
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(MiuixTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp),
    ) {
        SettingSwitch("亮屏锁屏", config.lockscreenEnabled, enabled) { value ->
            onChange { it.copy(lockscreenEnabled = value) }
        }
        SettingSwitch("息屏显示", config.alwaysOnEnabled, enabled) { value ->
            onChange { it.copy(alwaysOnEnabled = value) }
        }
        SettingSwitch("应用内指纹验证", config.appPromptEnabled, enabled, summary = "使用亮屏样式") { value ->
            onChange { it.copy(appPromptEnabled = value) }
        }
    }
    if (!connected) {
        Text("连接 LSPosed 后可以切换", fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

@Composable
private fun SettingSwitch(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    summary: String? = null,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, fontSize = 16.sp)
            if (summary != null) {
                Text(summary, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
        Switch(checked, onChange, modifier = Modifier.semantics { contentDescription = label }, enabled = enabled)
    }
}

private val Scene.title: String
    get() = if (this == Scene.LOCKSCREEN) "亮屏" else "息屏"

private val ArtworkType.title: String
    get() = when (this) {
        ArtworkType.SYSTEM -> "系统图标"
        ArtworkType.MOTION -> "动图"
        ArtworkType.IMAGE -> "图片"
        ArtworkType.TEXT -> "文字"
    }
