package top.onering.hyperfingerprint.ui

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.onering.hyperfingerprint.R
import top.onering.hyperfingerprint.config.Artwork
import top.onering.hyperfingerprint.config.ArtworkType
import top.onering.hyperfingerprint.config.FingerprintApplication
import top.onering.hyperfingerprint.config.FingerprintConfig
import top.onering.hyperfingerprint.config.ProfileStore
import top.onering.hyperfingerprint.config.Scene
import top.onering.hyperfingerprint.config.prepareArtwork
import top.onering.hyperfingerprint.config.readArtworkBytes
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.ColorPicker
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.FingerprintFacePassword
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val store get() = (application as FingerprintApplication).profiles
    private var activePreview: Pair<String, CancellationSignal>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { FingerprintTheme { FingerprintEditor(store, ::openPreview) } }
    }

    private fun openPreview(id: String, scene: Scene) {
        closePreview()
        val strong = BiometricManager.Authenticators.BIOMETRIC_STRONG
        if (getSystemService(BiometricManager::class.java).canAuthenticate(strong) != BiometricManager.BIOMETRIC_SUCCESS) {
            store.endPreview(id)
            Toast.makeText(this, "请先录入指纹，或在指纹解锁恢复后重试", Toast.LENGTH_SHORT).show()
            return
        }
        val signal = CancellationSignal()
        activePreview = id to signal
        try {
            BiometricPrompt.Builder(this)
                .setTitle("${scene.title}指纹预览")
                .setAllowedAuthenticators(strong)
                .setNegativeButton("关闭", mainExecutor) { _, _ -> closePreview(id) }
                .build()
                .authenticate(signal, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        closePreview(id)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        closePreview(id)
                    }
                })
        } catch (failure: RuntimeException) {
            closePreview(id)
            throw failure
        }
    }

    private fun closePreview(id: String? = null) {
        val current = activePreview ?: return
        if (id != null && current.first != id) return
        activePreview = null
        current.second.cancel()
        store.endPreview(current.first)
    }

    override fun onDestroy() {
        closePreview()
        super.onDestroy()
    }
}

internal data class Draft(val artwork: Artwork, val staged: ByteArray? = null)

@Composable
private fun FingerprintTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val controller = remember(dark) {
        ThemeController(colorSchemeMode = if (dark) ColorSchemeMode.Dark else ColorSchemeMode.Light)
    }
    MiuixTheme(controller = controller, content = content)
}

@Composable
private fun FingerprintEditor(store: ProfileStore, openPreview: (String, Scene) -> Unit) {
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
    val ready = draft.staged != null || draft.artwork.isReady
    val scheme = MiuixTheme.colorScheme
    val scroll = rememberSaveable(scene, settingsOpen, saver = ScrollState.Saver) { ScrollState(0) }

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
            SmallTopAppBar(
                title = "澎湃指纹",
                actions = {
                    val canPreview = state.connected && !busy && ready
                    IconButton(
                        enabled = canPreview,
                        minWidth = 48.dp,
                        minHeight = 48.dp,
                        onClick = {
                            val target = scene
                            submit("无法打开指纹预览") {
                                val id = store.beginPreview(target, draft.artwork, draft.staged)
                                openPreview(id, target)
                            }
                        },
                    ) {
                        Icon(
                            painter = rememberSymbolPainter(MiuixIcons.Symbol.FingerprintFacePassword),
                            contentDescription = "预览",
                            tint = if (canPreview) scheme.onSurface else scheme.disabledOnSecondaryVariant,
                        )
                    }
                },
            )
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(scheme.surface).imePadding()) {
                if (!settingsOpen) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!state.connected) {
                            Text(
                                "请在 LSPosed 启用模块并勾选「系统界面」",
                                fontSize = 12.sp,
                                color = scheme.onSurfaceVariantSummary,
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
                            enabled = state.connected && !busy && ready && (draft.staged != null || draft.artwork != applied),
                            minHeight = 50.dp,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                }
                NavigationBar {
                    NavigationBarItem(
                        selected = !settingsOpen && scene == Scene.LOCKSCREEN,
                        onClick = {
                            scene = Scene.LOCKSCREEN
                            settingsOpen = false
                        },
                        icon = ImageVector.vectorResource(R.drawable.ic_nav_light),
                        label = "亮屏", enabled = !busy,
                    )
                    NavigationBarItem(
                        selected = !settingsOpen && scene == Scene.ALWAYS_ON,
                        onClick = {
                            scene = Scene.ALWAYS_ON
                            settingsOpen = false
                        },
                        icon = ImageVector.vectorResource(R.drawable.ic_nav_dark),
                        label = "息屏", enabled = !busy,
                    )
                    NavigationBarItem(
                        selected = settingsOpen,
                        onClick = { settingsOpen = true },
                        icon = ImageVector.vectorResource(R.drawable.ic_nav_settings),
                        label = "设置", enabled = !busy,
                    )
                }
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).displayCutoutPadding()
                .verticalScroll(scroll).padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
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
                val contentEdit: (Artwork) -> Unit = { drafts[scene] = draft.copy(artwork = it) }
                ArtworkControls(
                    draft,
                    enabled = !busy,
                    onType = { type ->
                        if (type != draft.artwork.type) {
                            val edited = if (type == ArtworkType.SYSTEM) Artwork()
                            else draft.artwork.copy(type = type, asset = null)
                            drafts[scene] = Draft(edited)
                        }
                    },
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
    onType: (ArtworkType) -> Unit,
    onEdit: (Artwork) -> Unit,
    onPick: () -> Unit,
) {
    val artwork = draft.artwork
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        OverlayDropdownPreference(
            items = ArtworkType.entries.map { it.title },
            selectedIndex = artwork.type.ordinal,
            title = "图标类型",
            enabled = enabled,
            onSelectedIndexChange = { onType(ArtworkType.entries[it]) },
        )
        if (artwork.type == ArtworkType.SYSTEM) return@Card
        Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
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
                TextColorPicker(artwork.color, enabled) { onEdit(artwork.copy(color = it)) }
            } else {
                val action = if (draft.staged != null || artwork.asset != null) "更换" else "选择"
                TextButton(
                    "$action${artwork.type.title}",
                    onClick = onPick,
                    enabled = enabled,
                    minHeight = 48.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
                SizeControl("图标大小", "${artwork.scale}%", artwork.scale, Artwork.SCALE_RANGE, enabled) {
                    onEdit(artwork.copy(scale = it))
                }
            }
            SizeControl("左右偏移", offsetLabel(artwork.offsetX, "左", "右"), artwork.offsetX, Artwork.OFFSET_RANGE, enabled) {
                onEdit(artwork.copy(offsetX = it))
            }
            SizeControl("上下偏移", offsetLabel(artwork.offsetY, "上", "下"), artwork.offsetY, Artwork.OFFSET_RANGE, enabled) {
                onEdit(artwork.copy(offsetY = it))
            }
        }
    }
}

private fun offsetLabel(value: Int, negative: String, positive: String): String = when {
    value < 0 -> "$negative ${-value} dp"
    value > 0 -> "$positive $value dp"
    else -> "0 dp"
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
private fun TextColorPicker(selected: Int, enabled: Boolean, onColor: (Int) -> Unit) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    var picked by rememberSaveable { mutableStateOf(selected) }
    TextButton(
        text = "文字颜色",
        onClick = {
            picked = selected
            showPicker = true
        },
        modifier = Modifier.fillMaxWidth(),
        minHeight = 48.dp,
        enabled = enabled,
    )
    OverlayDialog(
        show = showPicker,
        title = "文字颜色",
        onDismissRequest = { showPicker = false },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ColorPicker(
                color = Color(picked),
                onColorChanged = { picked = it.toArgb() },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton("取消", onClick = { showPicker = false }, modifier = Modifier.weight(1f))
                TextButton(
                    "确定",
                    onClick = {
                        onColor(picked)
                        showPicker = false
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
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
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        SwitchPreference(
            config.lockscreenEnabled, { value -> onChange { it.copy(lockscreenEnabled = value) } },
            title = "亮屏锁屏", enabled = enabled,
        )
        SwitchPreference(
            config.alwaysOnEnabled, { value -> onChange { it.copy(alwaysOnEnabled = value) } },
            title = "息屏显示", enabled = enabled,
        )
        SwitchPreference(
            config.appPromptEnabled, { value -> onChange { it.copy(appPromptEnabled = value) } },
            title = "应用内指纹验证", summary = "使用亮屏样式", enabled = enabled,
        )
    }
    if (!connected) {
        Text("连接 LSPosed 后可以切换", fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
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
