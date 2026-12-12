package top.onering.hyperfingerprint.ui

import android.animation.ValueAnimator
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
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.onering.hyperfingerprint.config.ARTWORK_MIME_TYPES
import top.onering.hyperfingerprint.config.Artwork
import top.onering.hyperfingerprint.config.ArtworkCacheTooLarge
import top.onering.hyperfingerprint.config.ArtworkChanged
import top.onering.hyperfingerprint.config.ArtworkEffect
import top.onering.hyperfingerprint.config.ArtworkType
import top.onering.hyperfingerprint.config.ConfigurationLevel
import top.onering.hyperfingerprint.config.FingerprintApplication
import top.onering.hyperfingerprint.config.FingerprintConfig
import top.onering.hyperfingerprint.config.PreparedArtwork
import top.onering.hyperfingerprint.config.PressEffect
import top.onering.hyperfingerprint.config.PressMode
import top.onering.hyperfingerprint.config.ProfileStore
import top.onering.hyperfingerprint.config.RootResult
import top.onering.hyperfingerprint.config.Scene
import top.onering.hyperfingerprint.config.checkRoot
import top.onering.hyperfingerprint.config.readArtworkBytes
import top.onering.hyperfingerprint.config.importArtwork
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.ColorPalette
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.TabRowDefaults
import top.yukonga.miuix.kmp.basic.TabRowWithContour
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
import top.yukonga.miuix.kmp.icon.symbol.AppSettings
import top.yukonga.miuix.kmp.icon.symbol.FingerprintFacePassword
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.MotionPhoto
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.symbol.toImageVector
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

    private fun openPreview(id: String, title: String) {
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
                .setTitle(title)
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

internal class ImportedPreview(private var decoded: PreparedArtwork?) {
    fun take(): PreparedArtwork? = decoded.also { decoded = null }
}

internal data class Draft(
    val artwork: Artwork,
    val staged: ByteArray? = null,
    val importedPreview: ImportedPreview? = null,
) {
    val isReady: Boolean get() = staged != null || artwork.isReady

    fun differsFrom(applied: Artwork): Boolean =
        staged != null || artwork.copy(cache = null) != applied.copy(cache = null)
}

private data class PressDraft(val mode: PressMode, val media: Draft, val aboveIcon: Boolean) {
    constructor(effect: PressEffect) : this(effect.mode, Draft(effect.artwork), effect.aboveIcon)

    val isReady: Boolean get() = mode != PressMode.CUSTOM || media.isReady

    fun differsFrom(applied: PressEffect) =
        mode != applied.mode || aboveIcon != applied.aboveIcon ||
            (mode == PressMode.CUSTOM && media.differsFrom(applied.artwork))

    fun toEffect() = PressEffect(mode, media.artwork, aboveIcon)
}

private enum class Page(val title: String, val icon: VariableSymbol) {
    HOME("首页", MiuixIcons.Symbol.HomeScreen),
    FINGERPRINT("指纹", MiuixIcons.Symbol.FingerprintFacePassword),
    ANIMATION("动效", MiuixIcons.Symbol.MotionPhoto),
    SETTINGS("设置", MiuixIcons.Symbol.AppSettings),
}

private data class EditTarget(val page: Page, val scene: Scene)

private data class PendingEdit(val job: Job, val cancellable: Boolean, val preview: Boolean)

private val lockScenes = listOf(Scene.ALWAYS_ON, Scene.LOCKSCREEN)
private val allScenes = lockScenes + Scene.APP

@Composable
private fun FingerprintTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val controller = remember(dark) {
        ThemeController(colorSchemeMode = if (dark) ColorSchemeMode.Dark else ColorSchemeMode.Light)
    }
    MiuixTheme(controller = controller, content = content)
}

@Composable
private fun FingerprintScreen(store: ProfileStore, openPreview: (String, String) -> Unit) {
    val state by store.state.collectAsState()
    val scopes = rememberCoroutineScope()
    val context = LocalContext.current
    val drafts = remember { mutableStateMapOf<Scene, Draft>() }
    val pressDrafts = remember { mutableStateMapOf<Scene, PressDraft>() }
    var selectedPage by rememberSaveable { mutableStateOf(Page.HOME) }
    var selectedFingerprint by rememberSaveable { mutableStateOf(Scene.LOCKSCREEN) }
    var selectedAnimation by rememberSaveable { mutableStateOf(Scene.LOCKSCREEN) }
    val pending = remember { mutableStateMapOf<EditTarget?, PendingEdit>() }
    var checkingRoot by remember { mutableStateOf(false) }
    var rootResult by rememberSaveable { mutableStateOf<RootResult?>(null) }
    var pickingScene by rememberSaveable { mutableStateOf(Scene.LOCKSCREEN) }
    var pickingAnimation by rememberSaveable { mutableStateOf(false) }
    var choosingSync by remember { mutableStateOf(false) }
    var overwriteSync by remember { mutableStateOf<Scene?>(null) }
    val config = state.config
    val simple = config.level == ConfigurationLevel.SIMPLE
    val detailed = config.level == ConfigurationLevel.DETAILED
    val pages = if (simple) Page.entries - Page.ANIMATION else Page.entries
    val navigationItems = remember(pages) {
        pages.map { GlassNavigationItem(it.icon.toImageVector(), it.title) }
    }
    val page = selectedPage.takeIf { it in pages } ?: Page.FINGERPRINT
    val fingerprintScenes = when (config.level) {
        ConfigurationLevel.SIMPLE -> listOf(Scene.LOCKSCREEN)
        ConfigurationLevel.STANDARD -> lockScenes
        ConfigurationLevel.DETAILED -> allScenes
    }
    val fingerprintScene = config.iconSource(selectedFingerprint)
    val animationScene = if (detailed) selectedAnimation else Scene.LOCKSCREEN
    val fingerprintLabel: (Scene) -> String = {
        if (config.level == ConfigurationLevel.STANDARD && it == Scene.LOCKSCREEN) "亮屏与应用" else it.title
    }
    val syncingPress = page == Page.ANIMATION
    val syncTargets = (if (syncingPress) allScenes - animationScene else fingerprintScenes - fingerprintScene)
        .filter { EditTarget(page, it) !in pending }
    val previewPending = pending.values.any { it.preview }
    fun syncLabel(scene: Scene) = if (syncingPress) scene.title else fingerprintLabel(scene)
    fun iconDraft(scene: Scene) = drafts[scene] ?: Draft(config.artwork(scene))
    fun pressDraft(scene: Scene) = pressDrafts[scene] ?: PressDraft(config.pressEffect(scene))

    val changedDraft = drafts[fingerprintScene]?.takeIf { it.differsFrom(config.artwork(fingerprintScene)) }
    val changedPress = pressDrafts[animationScene]?.takeIf { it.differsFrom(config.pressEffect(animationScene)) }
    val canApply = state.connected && when (page) {
        Page.FINGERPRINT -> EditTarget(page, fingerprintScene) !in pending && changedDraft?.isReady == true
        Page.ANIMATION -> EditTarget(page, animationScene) !in pending && changedPress?.isReady == true
        else -> false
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

    fun submit(
        error: String,
        target: EditTarget? = null,
        cancellable: Boolean = false,
        preview: Boolean = false,
        action: suspend () -> Unit,
    ) {
        if (target in pending || (preview && pending.values.any { it.preview })) return
        val job = scopes.launch(start = CoroutineStart.LAZY) {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (tooLarge: ArtworkCacheTooLarge) {
                notice(checkNotNull(tooLarge.message))
            } catch (changed: ArtworkChanged) {
                notice(checkNotNull(changed.message))
            } catch (_: Exception) {
                notice(error)
            }
        }
        pending[target] = PendingEdit(job, cancellable, preview)
        job.invokeOnCompletion {
            scopes.launch { if (pending[target]?.job === job) pending.remove(target) }
        }
        job.start()
    }

    fun applyDraft(scene: Scene) {
        if (page != Page.FINGERPRINT || fingerprintScene != scene || !state.connected) return
        val draft = drafts[scene]?.takeIf { it.isReady && it.differsFrom(state.config.artwork(scene)) } ?: return
        submit("应用失败，请检查素材和 LSPosed 连接", EditTarget(Page.FINGERPRINT, scene), cancellable = true) {
            if (draft.artwork.type != ArtworkType.SYSTEM) notice("正在后台生成图标缓存")
            store.save(scene, draft.artwork, draft.staged)
            drafts.remove(scene)
            notice(if (simple) "已应用" else "已应用到${fingerprintLabel(scene)}")
        }
    }

    fun applyPressDraft(scene: Scene) {
        if (page != Page.ANIMATION || animationScene != scene || !state.connected) return
        val draft = changedPress?.takeIf { it.isReady } ?: return
        val previous = config.pressEffect(scene).artwork
        submit("应用失败，请检查素材和 LSPosed 连接", EditTarget(Page.ANIMATION, scene), cancellable = true) {
            if (draft.mode == PressMode.CUSTOM && (previous.cache == null || draft.media.differsFrom(previous))) {
                notice("正在后台生成动效缓存")
            }
            store.savePressEffect(scene, draft.toEffect(), draft.media.staged.takeIf { draft.mode == PressMode.CUSTOM })
            pressDrafts.remove(scene)
            notice(if (detailed) "已应用到${scene.title}" else "已应用")
        }
    }

    suspend fun copyMedia(draft: Draft): Draft {
        val bytes = draft.staged ?: draft.artwork.asset?.let { store.readAsset(it) }
        return Draft(draft.artwork.copy(asset = null, cache = null), bytes)
    }

    fun syncTo(target: Scene) {
        submit("无法同步素材", EditTarget(page, target)) {
            val needsApply = if (syncingPress) {
                val draft = pressDraft(animationScene)
                val applied = config.pressEffect(target)
                val media = if (draft.mode == PressMode.CUSTOM) copyMedia(draft.media) else Draft(applied.artwork)
                val copied = draft.copy(media = media)
                pressDrafts[target] = copied
                if (selectedPage == Page.ANIMATION && selectedAnimation == animationScene) selectedAnimation = target
                copied.differsFrom(applied)
            } else {
                val draft = iconDraft(fingerprintScene)
                val copied = copyMedia(draft)
                drafts[target] = copied
                if (selectedPage == Page.FINGERPRINT && config.iconSource(selectedFingerprint) == fingerprintScene) {
                    selectedFingerprint = target
                }
                copied.differsFrom(config.artwork(target))
            }
            if (needsApply) notice("已复制，点右下角的勾生效")
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val target = pickingScene
        val isPress = pickingAnimation
        val press = if (isPress) pressDraft(target) else null
        val previous = press?.media ?: iconDraft(target)
        val editTarget = EditTarget(if (isPress) Page.ANIMATION else Page.FINGERPRINT, target)
        val needsFirstFrame = (!isPress && target == Scene.ALWAYS_ON) || !ValueAnimator.areAnimatorsEnabled()
        submit("无法读取素材，请检查格式和大小", editTarget) {
            val imported = withContext(Dispatchers.IO) {
                val bytes = checkNotNull(context.contentResolver.openInputStream(uri))
                    .use { it.readArtworkBytes() }
                val (mediaType, decoded) = importArtwork(bytes, needsFirstFrame)
                val artwork = previous.artwork.copy(type = mediaType, asset = null, cache = null)
                Draft(artwork, bytes, ImportedPreview(decoded))
            }
            if (press != null) pressDrafts[target] = press.copy(media = imported)
            else drafts[target] = imported
        }
    }

    BackHandler(page != Page.HOME) { selectedPage = Page.HOME }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            GlassNavigationBar(
                items = navigationItems,
                selectedIndex = pages.indexOf(page),
                onSelect = { selectedPage = pages[it] },
                backdrop = backdrop,
                modifier = Modifier.imePadding().navigationBarsPadding()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                defaultWindowInsetsPadding = false,
                trailingAction = if ((page == Page.FINGERPRINT && changedDraft != null) ||
                    (page == Page.ANIMATION && changedPress != null)) {
                    {
                        val label = when {
                            page == Page.ANIMATION -> if (detailed) "应用${animationScene.title}动效" else "应用动效"
                            simple -> "应用指纹"
                            else -> "应用到${fingerprintLabel(fingerprintScene)}"
                        }
                        GlassIconButton(
                            onClick = {
                                if (canApply) {
                                    if (page == Page.ANIMATION) applyPressDraft(animationScene)
                                    else applyDraft(fingerprintScene)
                                }
                            },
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
        OverlayDialog(show = choosingSync, title = "同步到", onDismissRequest = { choosingSync = false }) {
            for (target in syncTargets) {
                ArrowPreference(
                    title = syncLabel(target),
                    onClick = {
                        choosingSync = false
                        val hasChanges = if (syncingPress) {
                            pressDrafts[target]?.differsFrom(config.pressEffect(target)) == true
                        } else {
                            drafts[target]?.differsFrom(config.artwork(target)) == true
                        }
                        if (hasChanges) overwriteSync = target
                        else syncTo(target)
                    },
                )
            }
        }
        val overwriteTarget = overwriteSync
        OverlayDialog(
            show = overwriteTarget != null,
            title = overwriteTarget?.let { "覆盖${syncLabel(it)}的未应用修改？" },
            onDismissRequest = { overwriteSync = null },
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton("取消", onClick = { overwriteSync = null }, modifier = Modifier.weight(1f))
                TextButton(
                    "覆盖",
                    onClick = {
                        overwriteSync = null
                        overwriteTarget?.let(::syncTo)
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
        val keyboardPadding = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
        val bottomClearance = (padding.calculateBottomPadding() - keyboardPadding).coerceAtLeast(0.dp)
        SlidingPages(
            selected = page,
            order = { it.ordinal },
            label = "Fingerprint page",
            modifier = Modifier.fillMaxSize().layerBackdrop(backdrop).background(scheme.surface)
                .padding(bottom = keyboardPadding).consumeWindowInsets(padding),
        ) { visiblePage ->
            val active = visiblePage == page
            if (visiblePage == Page.HOME) {
                FingerprintPageBody(bottomClearance) {
                    FingerprintHome(
                        state = state,
                        checkingConnection = checkingConnection,
                        rootResult = rootResult,
                        checkingRoot = checkingRoot,
                        onCheckRoot = { if (active) requestRoot(restart = false) },
                        onRestartSystemUi = { if (active) requestRoot(restart = true) },
                    )
                }
            } else if (visiblePage == Page.SETTINGS) {
                FingerprintSettings(
                    config,
                    safeMode = state.safeMode,
                    connected = state.connected,
                    busy = null in pending,
                    active = active,
                    bottomClearance = bottomClearance,
                    onChange = { change -> submit("无法保存设置") { store.updateConfig(change) } },
                    onSafeMode = { value -> submit("无法保存安全模式") { store.setSafeMode(value) } },
                )
            } else if (visiblePage == Page.ANIMATION) {
                EditorPage(
                    visiblePage,
                    bottomClearance,
                    scene = animationScene,
                    actions = {
                        val scene = animationScene
                        val draft = pressDraft(scene)
                        val target = EditTarget(Page.ANIMATION, scene)
                        val operation = pending[target]
                        val enabled = operation == null
                        EditorPreviewAction(
                            operation,
                            enabled && !previewPending && config.enabled && !state.safeMode && state.connected && draft.isReady,
                        ) {
                            submit("无法打开动效预览", target, cancellable = true, preview = true) {
                                val staged = draft.media.staged.takeIf { draft.mode == PressMode.CUSTOM }
                                val id = store.beginPressPreview(scene, shared = !detailed, draft.toEffect(), staged)
                                if (selectedPage == Page.ANIMATION && (!detailed || selectedAnimation == scene)) {
                                    openPreview(id, if (detailed) "${scene.title}动效预览" else "指纹动效预览")
                                } else store.endPreview(id)
                            }
                        }
                    },
                    categories = { if (detailed) SceneTabs(allScenes, animationScene, enabled = active) { selectedAnimation = it } },
                    preview = { scene ->
                        val draft = pressDraft(scene)
                        val artwork = config.artwork(config.iconSource(scene))
                        val effect = draft.media.takeIf { draft.mode == PressMode.CUSTOM && it.isReady }
                        ArtworkPreview(
                            Draft(artwork), scene, store, state.connected,
                            effect = effect, effectAboveIcon = draft.aboveIcon, showGuide = false,
                        )
                    },
                ) { scene ->
                    val applied = config.pressEffect(scene)
                    val draft = pressDraft(scene)
                    val target = EditTarget(Page.ANIMATION, scene)
                    val enabled = target !in pending
                    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                        OverlayDropdownPreference(
                            title = "按压动效",
                            items = listOf("跟随系统", "关闭动效", "自定义动效"),
                            selectedIndex = draft.mode.ordinal,
                            enabled = enabled,
                            onSelectedIndexChange = { pressDrafts[scene] = draft.copy(mode = PressMode.entries[it]) },
                        )
                        if (draft.mode != PressMode.OFF) {
                            OverlayDropdownPreference(
                                title = "动效图层",
                                items = listOf("图标下方", "图标上方"),
                                selectedIndex = if (draft.aboveIcon) 1 else 0,
                                enabled = enabled,
                                onSelectedIndexChange = { pressDrafts[scene] = draft.copy(aboveIcon = it == 1) },
                            )
                        }
                        if (draft.mode == PressMode.CUSTOM) {
                            Column(
                                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TextButton(
                                    if (draft.media.isReady) "更换素材" else "选择图片或动图",
                                    onClick = {
                                        pickingAnimation = true
                                        pickingScene = scene
                                        picker.launch(ARTWORK_MIME_TYPES)
                                    },
                                    enabled = enabled,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                val media = draft.media.artwork
                                ArtworkSizeControl("动效大小", media, enabled, backdrop) {
                                    pressDrafts[scene] = draft.copy(media = draft.media.copy(artwork = it))
                                }
                                ArtworkPositionControls("动效", media, enabled, backdrop) {
                                    pressDrafts[scene] = draft.copy(media = draft.media.copy(artwork = it))
                                }
                            }
                        }
                    }
                    if (!simple && !detailed) {
                        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                            SwitchPreference(
                                config.allowSharedAppPress,
                                {
                                    submit("无法保存应用内动效设置") {
                                        store.updateConfig { current -> current.copy(allowSharedAppPress = it) }
                                    }
                                },
                                title = "应用内指纹动效",
                                enabled = enabled && state.connected,
                            )
                        }
                    }
                    val default = PressEffect.defaultFor(scene)
                    EditorActions(
                        onSync = if (detailed) ({ choosingSync = true }) else null,
                        syncEnabled = enabled && syncTargets.isNotEmpty() && draft.isReady,
                        resetEnabled = enabled && (applied != default || draft.toEffect() != default || draft.media.staged != null),
                        onReset = {
                            submit("无法恢复默认动效", target) {
                                if (applied != default) store.resetPressEffect(scene)
                                pressDrafts.remove(scene)
                                notice("已恢复默认动效")
                            }
                        },
                    )
                }
            } else {
                EditorPage(
                    visiblePage,
                    bottomClearance,
                    scene = fingerprintScene,
                    actions = {
                        val scene = fingerprintScene
                        val draft = iconDraft(scene)
                        val target = EditTarget(Page.FINGERPRINT, scene)
                        val operation = pending[target]
                        val canPreview = operation == null && !previewPending && config.enabled &&
                            !state.safeMode && state.connected && draft.isReady
                        EditorPreviewAction(operation, canPreview) {
                            submit("无法打开指纹预览", target, cancellable = true, preview = true) {
                                val id = store.beginPreview(scene, draft.artwork, draft.staged)
                                if (selectedPage == Page.FINGERPRINT && config.iconSource(selectedFingerprint) == scene) {
                                    openPreview(id, if (simple) "指纹预览" else "${fingerprintLabel(scene)}指纹预览")
                                } else store.endPreview(id)
                            }
                        }
                    },
                    categories = {
                        if (!simple) SceneTabs(fingerprintScenes, fingerprintScene, fingerprintLabel, active) {
                            selectedFingerprint = it
                        }
                    },
                    preview = { scene -> ArtworkPreview(iconDraft(scene), scene, store, state.connected) },
                ) { scene ->
                    val applied = config.artwork(scene)
                    val draft = iconDraft(scene)
                    val target = EditTarget(Page.FINGERPRINT, scene)
                    val enabled = target !in pending
                    val contentEdit: (Artwork) -> Unit = { drafts[scene] = draft.copy(artwork = it) }
                    ArtworkControls(
                        draft,
                        backdrop = backdrop,
                        enabled = enabled,
                        onType = { type ->
                            val edited = if (type == ArtworkType.SYSTEM) Artwork()
                            else draft.artwork.copy(type = type, asset = null, cache = null)
                            drafts[scene] = Draft(edited)
                        },
                        onEdit = contentEdit,
                        onPick = {
                            pickingAnimation = false
                            pickingScene = scene
                            picker.launch(ARTWORK_MIME_TYPES)
                        },
                    )
                    EditorActions(
                        onSync = if (!simple) ({ choosingSync = true }) else null,
                        syncEnabled = enabled && syncTargets.isNotEmpty() && draft.isReady,
                        resetEnabled = enabled &&
                            (draft.artwork.type != ArtworkType.SYSTEM || applied.type != ArtworkType.SYSTEM),
                        onReset = {
                            submit("无法恢复默认样式", target) {
                                if (applied.type != ArtworkType.SYSTEM) store.save(scene, Artwork(), null)
                                drafts.remove(scene)
                                notice("已恢复系统图标")
                            }
                        },
                    )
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
private fun EditorActions(
    onSync: (() -> Unit)?,
    syncEnabled: Boolean,
    resetEnabled: Boolean,
    onReset: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (onSync != null) {
            TextButton("同步到…", onSync, modifier = Modifier.weight(1f), minHeight = 48.dp, enabled = syncEnabled)
        }
        TextButton("恢复默认", onReset, modifier = Modifier.weight(1f), minHeight = 48.dp, enabled = resetEnabled)
    }
}

@Composable
private fun SceneTabs(
    scenes: List<Scene>,
    selected: Scene,
    label: (Scene) -> String = { it.title },
    enabled: Boolean,
    onSelect: (Scene) -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    TabRowWithContour(
        tabs = scenes.map(label),
        selectedTabIndex = scenes.indexOf(selected),
        onTabSelected = { if (enabled) onSelect(scenes[it]) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
        colors = TabRowDefaults.tabRowColors(
            backgroundColor = scheme.surfaceContainer,
            contentColor = scheme.onSurface,
            selectedBackgroundColor = scheme.onSurface.copy(alpha = 0.07f),
            selectedContentColor = scheme.onSurface,
        ),
        maxWidth = 320.dp,
        height = 44.dp,
        cornerRadius = 22.dp,
        itemSpacing = 0.dp,
    )
}

@Composable
private fun EditorPreviewAction(operation: PendingEdit?, enabled: Boolean, onPreview: () -> Unit) {
    if (operation?.cancellable == true) {
        TextButton("取消", onClick = { operation.job.cancel() }, enabled = !operation.job.isCancelled)
    } else {
        PromptPreviewButton(enabled, onPreview)
    }
}

@Composable
private fun PromptPreviewButton(enabled: Boolean, onClick: () -> Unit) {
    val scheme = MiuixTheme.colorScheme
    IconButton(enabled = enabled, minWidth = 48.dp, minHeight = 48.dp, onClick = onClick) {
        Icon(
            painter = rememberSymbolPainter(MiuixIcons.Symbol.FingerprintFacePassword),
            contentDescription = "预览",
            tint = if (enabled) scheme.onSurface else scheme.disabledOnSecondaryVariant,
        )
    }
}

@Composable
private fun EditorPage(
    page: Page,
    bottomClearance: Dp,
    scene: Scene,
    actions: @Composable RowScope.() -> Unit,
    categories: @Composable () -> Unit,
    preview: @Composable (Scene) -> Unit,
    content: @Composable ColumnScope.(Scene) -> Unit,
) {
    Column(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) {
        SmallTopAppBar(title = page.title, actions = actions)
        categories()
        SlidingPages(
            selected = scene,
            order = allScenes::indexOf,
            label = "Editor scene",
        ) { visibleScene ->
            FingerprintPageBody(bottomClearance, preview = { preview(visibleScene) }) {
                content(visibleScene)
            }
        }
    }
}

@Composable
private fun FingerprintPageBody(
    bottomClearance: Dp,
    preview: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val home = preview == null
    val insets = if (home) {
        Modifier.displayCutoutPadding().statusBarsPadding()
    } else {
        Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
    }
    val horizontalPadding = if (home) 16.dp else 20.dp
    Column(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) {
        if (preview != null) {
            BoxWithConstraints(
                Modifier.fillMaxWidth().then(insets)
                    .padding(start = horizontalPadding, top = 8.dp, end = horizontalPadding),
            ) {
                val previewLimit = (maxHeight - bottomClearance).coerceAtLeast(0.dp) / 2
                Box(Modifier.heightIn(max = previewLimit), content = { preview() })
            }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().then(insets)
                .padding(top = if (preview != null) 14.dp else 0.dp)
                .verticalScroll(rememberScrollState())
                .padding(start = horizontalPadding, end = horizontalPadding, bottom = bottomClearance + 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}

private val artworkChoices = listOf(ArtworkType.SYSTEM, ArtworkType.IMAGE, ArtworkType.TEXT)
private val artworkChoiceTitles = artworkChoices.map { if (it.isMedia) "图片或动图" else it.title }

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
    val choice = if (artwork.type.isMedia) ArtworkType.IMAGE else artwork.type
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        OverlayDropdownPreference(
            items = artworkChoiceTitles,
            selectedIndex = artworkChoices.indexOf(choice),
            title = "图标类型",
            enabled = enabled,
            onSelectedIndexChange = { index ->
                val selected = artworkChoices[index]
                if (selected != choice) onType(selected)
            },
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
                TextButton(
                    if (draft.isReady) "更换素材" else "选择图片或动图",
                    onClick = onPick,
                    enabled = enabled,
                    minHeight = 48.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
                ArtworkSizeControl("图标大小", artwork, enabled, backdrop, onEdit)
            }
            ArtworkPositionControls("图标", artwork, enabled, backdrop, onEdit)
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
private fun ArtworkSizeControl(
    label: String, artwork: Artwork, enabled: Boolean, backdrop: LayerBackdrop, onEdit: (Artwork) -> Unit,
) {
    SizeControl(label, artwork.scale, Artwork.SCALE_RANGE, "%", enabled, backdrop) {
        onEdit(artwork.copy(scale = it))
    }
}

@Composable
private fun ArtworkPositionControls(
    name: String, artwork: Artwork, enabled: Boolean, backdrop: LayerBackdrop, onEdit: (Artwork) -> Unit,
) {
    SizeControl("左右偏移", artwork.offsetX, Artwork.OFFSET_RANGE, "dp", enabled, backdrop, "左" to "右") {
        onEdit(artwork.copy(offsetX = it))
    }
    SizeControl("上下偏移", artwork.offsetY, Artwork.OFFSET_RANGE, "dp", enabled, backdrop, "上" to "下") {
        onEdit(artwork.copy(offsetY = it))
    }
    SizeControl("${name}不透明度", artwork.opacity, Artwork.OPACITY_RANGE, "%", enabled, backdrop) {
        onEdit(artwork.copy(opacity = it))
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
                fontSize = MiuixTheme.textStyles.body2.fontSize,
                color = MiuixTheme.colorScheme.onSurfaceVariantActions,
            )
        },
        bottomAction = {
            ArtworkSlider(
                value = value,
                range = range,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
                enabled = enabled,
                onChange = onChange,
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

private val Scene.title: String
    get() = when (this) {
        Scene.LOCKSCREEN -> "亮屏"
        Scene.ALWAYS_ON -> "息屏"
        Scene.APP -> "应用"
    }

private val ArtworkType.title: String
    get() = when (this) {
        ArtworkType.SYSTEM -> "系统图标"
        ArtworkType.MOTION -> "动图"
        ArtworkType.IMAGE -> "图片"
        ArtworkType.TEXT -> "文字"
    }

internal val ConfigurationLevel.title: String
    get() = when (this) {
        ConfigurationLevel.SIMPLE -> "简单"
        ConfigurationLevel.STANDARD -> "标准"
        ConfigurationLevel.DETAILED -> "详细"
    }
