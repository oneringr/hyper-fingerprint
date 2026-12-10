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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndSelectAll
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.onering.hyperfingerprint.R
import top.onering.hyperfingerprint.config.Artwork
import top.onering.hyperfingerprint.config.ArtworkCacheTooLarge
import top.onering.hyperfingerprint.config.ArtworkEffect
import top.onering.hyperfingerprint.config.ArtworkType
import top.onering.hyperfingerprint.config.FingerprintApplication
import top.onering.hyperfingerprint.config.FingerprintConfig
import top.onering.hyperfingerprint.config.ProfileStore
import top.onering.hyperfingerprint.config.RootResult
import top.onering.hyperfingerprint.config.Scene
import top.onering.hyperfingerprint.config.checkRoot
import top.onering.hyperfingerprint.config.prepareArtwork
import top.onering.hyperfingerprint.config.readArtworkBytes
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.ColorPalette
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationBarDefaults
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.FingerprintFacePassword
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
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
        setContent { FingerprintTheme { FingerprintScreen(store, ::openPreview) } }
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

internal data class Draft(val artwork: Artwork, val staged: ByteArray? = null) {
    val isReady: Boolean get() = staged != null || artwork.isReady

    fun differsFrom(applied: Artwork): Boolean = staged != null || artwork != applied
}

private enum class Page(val title: String, val icon: Int, val scene: Scene? = null) {
    HOME("首页", R.drawable.ic_nav_home),
    LIGHT("亮屏", R.drawable.ic_nav_light, Scene.LOCKSCREEN),
    DARK("息屏", R.drawable.ic_nav_dark, Scene.ALWAYS_ON),
    SETTINGS("设置", R.drawable.ic_nav_settings),
}

@Composable
private fun FingerprintTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val controller = remember(dark) {
        ThemeController(colorSchemeMode = if (dark) ColorSchemeMode.Dark else ColorSchemeMode.Light)
    }
    MiuixTheme(controller = controller, content = content)
}

@Composable
private fun FingerprintScreen(store: ProfileStore, openPreview: (String, Scene) -> Unit) {
    val state by store.state.collectAsState()
    val scopes = rememberCoroutineScope()
    val context = LocalContext.current
    val drafts = remember { mutableStateMapOf<Scene, Draft>() }
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    var busy by remember { mutableStateOf(false) }
    var checkingRoot by remember { mutableStateOf(false) }
    var rootResult by rememberSaveable { mutableStateOf<RootResult?>(null) }
    var pickingScene by rememberSaveable { mutableStateOf(Scene.LOCKSCREEN) }
    var pickingType by rememberSaveable { mutableStateOf(ArtworkType.IMAGE) }
    val selectedScene = page.scene
    val changedDraft = selectedScene?.let { scene ->
        drafts[scene]?.takeIf { it.differsFrom(state.config.artwork(scene)) }
    }
    val scheme = MiuixTheme.colorScheme
    val backdrop = rememberLayerBackdrop()
    var checkingConnection by remember { mutableStateOf(true) }
    LaunchedEffect(state.connected) {
        if (!state.connected && checkingConnection) delay(1_200)
        checkingConnection = false
    }

    fun notice(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    fun requestRoot(restart: Boolean) {
        if (checkingRoot) return
        checkingRoot = true
        scopes.launch {
            try {
                val result = checkRoot(restartSystemUi = restart)
                rootResult = result
                when (result) {
                    RootResult.GRANTED -> if (restart) notice("正在重启系统界面") else Unit
                    RootResult.REQUIRED -> notice("请在 Root 管理器中为「澎湃指纹」授权")
                    RootResult.TIMED_OUT -> notice("Root 授权超时，请重试")
                    RootResult.RESTART_FAILED -> notice("无法重启系统界面")
                }
            } finally {
                checkingRoot = false
            }
        }
    }

    fun submit(error: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scopes.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (tooLarge: ArtworkCacheTooLarge) {
                notice(checkNotNull(tooLarge.message))
            } catch (_: Exception) {
                notice(error)
            } finally {
                busy = false
            }
        }
    }

    fun applyDraft(scene: Scene) {
        if (page.scene != scene || !state.connected) return
        val draft = drafts[scene]?.takeIf { it.isReady && it.differsFrom(state.config.artwork(scene)) } ?: return
        submit("应用失败，请检查素材和 LSPosed 连接") {
            if (draft.artwork.type != ArtworkType.SYSTEM) notice("正在后台生成图标缓存")
            store.save(scene, draft.artwork, draft.staged)
            drafts.remove(scene)
            notice("已应用到${scene.title}")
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

    BackHandler(page != Page.HOME) { page = Page.HOME }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            GlassNavigationBar(
                items = Page.entries.map { GlassNavigationItem(ImageVector.vectorResource(it.icon), it.title) },
                selectedIndex = page.ordinal,
                onSelect = { if (!busy) page = Page.entries[it] },
                backdrop = backdrop,
                modifier = Modifier.imePadding().navigationBarsPadding()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                defaultWindowInsetsPadding = false,
                trailingAction = if (selectedScene != null && changedDraft != null) {
                    {
                        val label = "应用到${selectedScene.title}"
                        val canApply = state.connected && !busy && changedDraft.isReady
                        GlassIconButton(
                            onClick = { if (canApply) applyDraft(selectedScene) },
                            modifier = if (canApply) Modifier else Modifier.clearAndSetSemantics {
                                contentDescription = label
                                role = Role.Button
                                disabled()
                            },
                            backdrop = backdrop,
                            size = GlassNavigationBarDefaults.Height,
                        ) {
                            Icon(
                                painter = rememberSymbolPainter(MiuixIcons.Symbol.Ok),
                                contentDescription = label,
                                tint = if (canApply) scheme.onBackground else scheme.disabledOnSecondaryVariant,
                            )
                        }
                    }
                } else {
                    null
                },
            )
        },
    ) { padding ->
        AnimatedContent(
            targetState = page,
            modifier = Modifier.fillMaxSize().layerBackdrop(backdrop).background(scheme.surface)
                .padding(padding).consumeWindowInsets(padding).clipToBounds(),
            transitionSpec = {
                val direction = if (targetState.ordinal > initialState.ordinal) SlideDirection.Start else SlideDirection.End
                val slide = tween<IntOffset>(250, easing = EaseOut)
                slideIntoContainer(direction, slide) togetherWith slideOutOfContainer(direction, slide)
            },
            label = "Fingerprint page",
        ) { visiblePage ->
            val active = visiblePage == page
            val scene = visiblePage.scene
            if (visiblePage == Page.HOME) {
                FingerprintPageLayout(visiblePage) {
                    FingerprintHome(
                        state = state,
                        checkingConnection = checkingConnection,
                        rootResult = rootResult,
                        checkingRoot = checkingRoot,
                        onCheckRoot = { if (active) requestRoot(restart = false) },
                        onRestartSystemUi = { if (active) requestRoot(restart = true) },
                        onScene = { target ->
                            if (active) page = if (target == Scene.LOCKSCREEN) Page.LIGHT else Page.DARK
                        },
                    )
                }
            } else if (scene == null) {
                FingerprintPageLayout(visiblePage) {
                    FingerprintSwitches(
                        state.config,
                        connected = state.connected,
                        busy = busy || !active,
                        onChange = { change -> submit("无法保存开关") { store.updateSwitches(change) } },
                    )
                }
            } else {
                val applied = state.config.artwork(scene)
                val draft = drafts[scene] ?: Draft(applied)
                val other = if (scene == Scene.LOCKSCREEN) Scene.ALWAYS_ON else Scene.LOCKSCREEN
                val canPreview = active && state.connected && !busy && draft.isReady
                FingerprintPageLayout(
                    visiblePage,
                    actions = {
                        IconButton(
                            enabled = canPreview,
                            minWidth = 48.dp,
                            minHeight = 48.dp,
                            onClick = {
                                submit("无法打开指纹预览") {
                                    val id = store.beginPreview(scene, draft.artwork, draft.staged)
                                    openPreview(id, scene)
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
                ) {
                    ArtworkPreview(draft, scene, store, state.connected)
                    val contentEdit: (Artwork) -> Unit = { drafts[scene] = draft.copy(artwork = it) }
                    ArtworkControls(
                        draft,
                        backdrop = backdrop,
                        enabled = active && !busy,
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
                                    page = if (other == Scene.LOCKSCREEN) Page.LIGHT else Page.DARK
                                    notice("已复制，点右下角的勾生效")
                                }
                            },
                            modifier = Modifier.weight(1f),
                            minHeight = 48.dp,
                            enabled = active && !busy && draft.isReady && draft.artwork.type != ArtworkType.SYSTEM,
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
                            enabled = active && !busy &&
                                (draft.artwork.type != ArtworkType.SYSTEM || applied.type != ArtworkType.SYSTEM),
                        )
                    }
                    if (!state.connected) {
                        Text(
                            "请在 LSPosed 启用模块并勾选「系统界面」",
                            fontSize = 12.sp,
                            color = scheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FingerprintPageLayout(
    page: Page,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberSaveable(saver = ScrollState.Saver) { ScrollState(0) }
    val home = page == Page.HOME
    val insets = if (home) {
        Modifier.displayCutoutPadding().statusBarsPadding()
    } else {
        Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
    }
    val horizontalPadding = if (home) 16.dp else 20.dp
    Column(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) {
        if (!home) SmallTopAppBar(title = stringResource(R.string.app_name), actions = actions)
        Column(
            Modifier.fillMaxSize().then(insets).verticalScroll(scroll)
                .padding(start = horizontalPadding, end = horizontalPadding, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}

@Composable
private fun ArtworkControls(
    draft: Draft,
    backdrop: LayerBackdrop,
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
                SizeControl("字号", artwork.fontSize, Artwork.FONT_RANGE, "sp", enabled, backdrop) {
                    onEdit(artwork.copy(fontSize = it))
                }
                ArtworkColorPicker("文字颜色", artwork.color, enabled) { onEdit(artwork.copy(color = it)) }
            } else {
                val action = if (draft.staged != null || artwork.asset != null) "更换" else "选择"
                TextButton(
                    "$action${artwork.type.title}",
                    onClick = onPick,
                    enabled = enabled,
                    minHeight = 48.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
                SizeControl("图标大小", artwork.scale, Artwork.SCALE_RANGE, "%", enabled, backdrop) {
                    onEdit(artwork.copy(scale = it))
                }
            }
            SizeControl("左右偏移", artwork.offsetX, Artwork.OFFSET_RANGE, "dp", enabled, backdrop, "左" to "右") {
                onEdit(artwork.copy(offsetX = it))
            }
            SizeControl("上下偏移", artwork.offsetY, Artwork.OFFSET_RANGE, "dp", enabled, backdrop, "上" to "下") {
                onEdit(artwork.copy(offsetY = it))
            }
            SizeControl("图标不透明度", artwork.opacity, Artwork.OPACITY_RANGE, "%", enabled, backdrop) {
                onEdit(artwork.copy(opacity = it))
            }
        }
    }
    if (artwork.type != ArtworkType.SYSTEM) {
        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            EffectControls("边框", "粗细", artwork.border, Artwork.BORDER_RANGE, enabled, backdrop) {
                onEdit(artwork.copy(border = it))
            }
            EffectControls("发光", "范围", artwork.glow, Artwork.GLOW_RANGE, enabled, backdrop) {
                onEdit(artwork.copy(glow = it))
            }
        }
    }
}

@Composable
private fun EffectControls(
    title: String,
    sizeLabel: String,
    effect: ArtworkEffect,
    sizeRange: IntRange,
    enabled: Boolean,
    backdrop: LayerBackdrop,
    onChange: (ArtworkEffect) -> Unit,
) {
    SwitchPreference(effect.enabled, { onChange(effect.copy(enabled = it)) }, title = title, enabled = enabled)
    if (effect.enabled) {
        Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SizeControl("$title$sizeLabel", effect.size, sizeRange, "dp", enabled, backdrop) {
                onChange(effect.copy(size = it))
            }
            ArtworkColorPicker("${title}颜色", effect.color, enabled) { onChange(effect.copy(color = it)) }
            SizeControl("${title}不透明度", effect.opacity, Artwork.OPACITY_RANGE, "%", enabled, backdrop) {
                onChange(effect.withOpacity(it))
            }
        }
    }
}

@Composable
private fun SizeControl(
    label: String,
    value: Int,
    range: IntRange,
    unit: String,
    enabled: Boolean,
    backdrop: LayerBackdrop,
    directions: Pair<String, String>? = null,
    onChange: (Int) -> Unit,
) {
    var showEntry by rememberSaveable { mutableStateOf(false) }
    val input = rememberTextFieldState()
    val suffix = if (unit == "%") "%" else " $unit"
    val valueLabel = when {
        directions != null && value < 0 -> "${directions.first} ${-value}$suffix"
        directions != null && value > 0 -> "${directions.second} $value$suffix"
        else -> "$value$suffix"
    }
    ArrowPreference(
        title = label,
        enabled = enabled,
        holdDownState = showEntry,
        insideMargin = PaddingValues(vertical = 8.dp),
        endActions = {
            Text(
                valueLabel,
                style = MiuixTheme.textStyles.main,
                color = MiuixTheme.colorScheme.onSurfaceVariantActions,
            )
        },
        bottomAction = {
            val keyPoints = remember(range) {
                listOf(range.first.toFloat(), ((range.first + range.last) / 2).toFloat(), range.last.toFloat())
            }
            Slider(
                value = value.toFloat(),
                onValueChange = { onChange(it.roundToInt()) },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
                enabled = enabled,
                valueRange = range.first.toFloat()..range.last.toFloat(),
                showKeyPoints = true,
                keyPoints = keyPoints,
                magnetThreshold = 0f,
            )
        },
        onClick = {
            input.setTextAndSelectAll(value.toString())
            showEntry = true
        },
    )
    val bounds = "${range.first}$suffix 至 ${range.last}$suffix"
    val hint = directions?.let { "，${it.first}为负，${it.second}为正" }.orEmpty()
    GlassDialog(
        show = showEntry,
        backdrop = backdrop,
        title = label,
        summary = bounds + hint,
        onDismissRequest = { showEntry = false },
    ) {
        val entered = input.text.toString().trim().replace('−', '-').toIntOrNull()?.takeIf { it in range }
        val focus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        fun confirm() {
            if (enabled && entered != null) {
                onChange(entered)
                keyboard?.hide()
                showEntry = false
            }
        }
        LaunchedEffect(showEntry) {
            if (showEntry) {
                focus.requestFocus()
                keyboard?.show()
            }
        }
        GlassTextField(
            state = input,
            modifier = Modifier.fillMaxWidth().focusRequester(focus)
                .semantics { contentDescription = label },
            enabled = enabled,
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (range.first < 0) KeyboardType.Text else KeyboardType.Number,
                imeAction = ImeAction.Done,
            ),
            onKeyboardAction = { confirm() },
            trailingIcon = {
                Text(
                    unit,
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                )
            },
        )
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassDialogButton(onClick = { showEntry = false }, modifier = Modifier.weight(1f)) {
                Text("取消", style = MiuixTheme.textStyles.button)
            }
            GlassDialogButton(
                onClick = ::confirm,
                modifier = Modifier.weight(1f),
                enabled = enabled && entered != null,
                role = GlassDialogButtonRole.Primary,
            ) {
                Text("确定", style = MiuixTheme.textStyles.button)
            }
        }
    }
}

@Composable
private fun ArtworkColorPicker(title: String, selected: Int, enabled: Boolean, onColor: (Int) -> Unit) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    var picked by rememberSaveable { mutableStateOf(selected) }
    var hex by rememberSaveable { mutableStateOf(colorHex(selected)) }
    TextButton(
        text = title,
        onClick = {
            picked = selected
            hex = colorHex(selected)
            showPicker = true
        },
        modifier = Modifier.fillMaxWidth(),
        minHeight = 48.dp,
        enabled = enabled,
    )
    OverlayDialog(
        show = showPicker,
        title = title,
        onDismissRequest = { showPicker = false },
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val color = Color(picked)
            val red = (color.red * 255).roundToInt()
            val green = (color.green * 255).roundToInt()
            val blue = (color.blue * 255).roundToInt()
            val alpha = (color.alpha * 100).roundToInt() / 100f
            Text("RGBA: $red, $green, $blue, $alpha", fontSize = 14.sp)

            ColorPalette(
                color = color,
                onColorChanged = { next ->
                    val updated = if (next.alpha == color.alpha) next else color.copy(alpha = next.alpha)
                    picked = updated.toArgb()
                    hex = colorHex(picked)
                },
                showPreview = false,
            )
            TextField(
                value = hex,
                onValueChange = { input ->
                    val digits = input.trim().removePrefix("#").uppercase()
                    if (digits.length <= 8 && digits.all { it in '0'..'9' || it in 'A'..'F' }) {
                        hex = digits
                        val argb = if (digits.length == 6) "FF$digits" else digits
                        if (argb.length == 8) picked = argb.toUInt(16).toInt()
                    }
                },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "HEX" },
                singleLine = true,
                leadingIcon = { Text("HEX: #", Modifier.padding(start = 12.dp, end = 2.dp)) },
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
                    enabled = hex.length == 6 || hex.length == 8,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

private fun colorHex(color: Int): String = color.toUInt().toString(16).uppercase().padStart(8, '0')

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
            title = "亮屏锁屏",
            summary = "锁屏点亮时使用「亮屏」页的样式。关闭后使用系统图标。",
            enabled = enabled,
        )
        SwitchPreference(
            config.alwaysOnEnabled, { value -> onChange { it.copy(alwaysOnEnabled = value) } },
            title = "息屏显示",
            summary = "息屏显示指纹时使用「息屏」页的样式。关闭后使用系统图标。",
            enabled = enabled,
        )
        SwitchPreference(
            config.appPromptEnabled, { value -> onChange { it.copy(appPromptEnabled = value) } },
            title = "应用内指纹验证",
            summary = "应用调起系统指纹弹窗时使用「亮屏」页的样式。关闭后使用系统图标。",
            enabled = enabled,
        )
    }
    if (!connected) {
        Text("连接 LSPosed 后可以切换", fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

private val Scene.title: String
    get() = if (this == Scene.LOCKSCREEN) "亮屏" else "息屏"

internal val ArtworkType.title: String
    get() = when (this) {
        ArtworkType.SYSTEM -> "系统图标"
        ArtworkType.MOTION -> "动图"
        ArtworkType.IMAGE -> "图片"
        ArtworkType.TEXT -> "文字"
    }
