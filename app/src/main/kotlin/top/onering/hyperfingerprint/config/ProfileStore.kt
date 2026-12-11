package top.onering.hyperfingerprint.config

import android.app.Application
import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class FingerprintApplication : Application() {
    val profiles = ProfileStore(this)

    override fun onCreate() {
        super.onCreate()
        profiles.connect()
    }
}

data class ProfileState(
    val config: FingerprintConfig = FingerprintConfig(),
    val connected: Boolean = false,
    val automaticSafeMode: Boolean = false,
) {
    val safeMode: Boolean get() = config.safeMode || automaticSafeMode
}

class ProfileStore(private val app: Application) {
    private data class Connection(val service: XposedService, val preferences: SharedPreferences)

    private val worker = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val writes = Mutex()
    private val safety = SystemUiSafety(app)
    private val mutableState = MutableStateFlow(ProfileState())
    val state = mutableState.asStateFlow()
    @Volatile private var connection: Connection? = null

    fun connect() {
        app.contentResolver.registerContentObserver(SystemUiSafety.tripUri, false, object : ContentObserver(
            Handler(Looper.getMainLooper()),
        ) {
            override fun onChange(selfChange: Boolean) {
                worker.launch {
                    writes.withLock {
                        val current = mutableState.value
                        mutableState.value = current.copy(automaticSafeMode = safety.tripTime(current.config) != 0L)
                    }
                }
            }
        })
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(service: XposedService) {
                worker.launch {
                    writes.withLock {
                        runCatching {
                            val prefs = service.getRemotePreferences(FingerprintConfig.GROUP)
                            val config = readConfig(prefs)
                            connection = Connection(service, prefs)
                            mutableState.value = connectedState(config)
                            for (scene in Scene.entries) {
                                val old = config.artwork(scene)
                                if (old.isReady && old.type != ArtworkType.SYSTEM && old.hasContour && old.cache == null) {
                                    runCatching { requireConnection().saveArtwork(scene, old, null) }
                                        .onFailure { Log.w("HyperFingerprint", "Unable to update $scene artwork cache", it) }
                                }
                            }
                        }.onFailure { Log.w("HyperFingerprint", "Unable to read LSPosed configuration", it) }
                    }
                }
            }

            override fun onServiceDied(service: XposedService) {
                worker.launch {
                    writes.withLock {
                        if (connection?.service === service) {
                            connection = null
                            mutableState.value = mutableState.value.copy(connected = false)
                        }
                    }
                }
            }
        })
    }

    suspend fun readAsset(name: String): ByteArray = withContext(Dispatchers.IO) {
        require(Artwork.ASSET_NAME.matches(name))
        requireConnection().readSource(name)
    }

    suspend fun updateConfig(edit: (FingerprintConfig) -> FingerprintConfig) = write {
        val updated = edit(readConfig(preferences))
        publish(updated)
    }

    suspend fun setSafeMode(enabled: Boolean) = updateConfig { config ->
        if (enabled) config.copy(safeMode = true)
        else config.copy(safeMode = false, safeModeResetAt = maxOf(System.currentTimeMillis(), safety.tripTime(config)))
    }

    suspend fun save(scene: Scene, artwork: Artwork, staged: ByteArray?) = worker.async {
        write { saveArtwork(scene, artwork, staged) }
    }.await()

    suspend fun savePressEffect(scene: Scene, effect: PressEffect, staged: ByteArray?) = worker.async {
        write {
            val original = readConfig(preferences)
            val previous = original.pressEffect(scene).artwork
            if (effect.mode == PressMode.CUSTOM) {
                require(effect.artwork.type.isMedia)
                saveMedia(scene, effect.artwork, staged, previous, original) { selected ->
                    original.withPressEffect(scene, effect.copy(artwork = selected))
                }
            } else {
                publish(original.withPressEffect(scene, effect.copy(artwork = previous)))
            }
        }
    }.await()

    suspend fun resetPressEffect(scene: Scene) = write {
        val original = readConfig(preferences)
        replaceArtworkConfig(original, original.withPressEffect(scene, PressEffect.defaultFor(scene)))
    }

    private suspend fun Connection.saveArtwork(scene: Scene, artwork: Artwork, staged: ByteArray?) {
        val original = readConfig(preferences)
        saveMedia(scene, artwork, staged, original.artwork(scene), original) { selected ->
            original.withArtwork(scene, selected)
        }
    }

    private suspend fun Connection.saveMedia(
        scene: Scene, artwork: Artwork, staged: ByteArray?, previous: Artwork,
        original: FingerprintConfig, update: (Artwork) -> FingerprintConfig,
    ) {
        val newAsset = staged?.let { "asset_${UUID.randomUUID()}" }
        val selected = artwork.copy(asset = newAsset ?: artwork.asset, cache = null)
        require(selected.isReady) { "请先选择素材或输入文字" }
        val retained = previous.cache?.takeIf { selected.sameRasterAs(previous) }
        var cache = retained
        try {
            if (newAsset != null) writeAsset(newAsset, staged)
            if (selected.type != ArtworkType.SYSTEM && cache == null) {
                cache = render(scene, selected, staged)
            }
            replaceArtworkConfig(original, update(selected.copy(cache = cache)))
        } catch (failure: Exception) {
            if (newAsset != null) discardAsset(newAsset)
            if (cache != retained) cache?.let { discardAsset(it.name) }
            throw failure
        }
    }

    suspend fun beginPreview(scene: Scene, artwork: Artwork, staged: ByteArray?) =
        write { preparePreview(scene, artwork, staged, null) }

    suspend fun beginPressPreview(scene: Scene, shared: Boolean, effect: PressEffect, staged: ByteArray?) =
        write {
            val config = readConfig(preferences)
            val artwork = config.activeArtwork(scene).takeIf { it.isReady } ?: Artwork()
            val saved = config.pressEffect(if (shared) Scene.LOCKSCREEN else scene).artwork
            preparePreview(scene, artwork, staged, effect, saved)
        }

    private suspend fun Connection.preparePreview(
        scene: Scene, artwork: Artwork, staged: ByteArray?, effect: PressEffect?,
        saved: Artwork = readConfig(preferences).artwork(scene),
    ): String {
        val id = UUID.randomUUID().toString()
        val temporary = staged?.let { "asset_$id" }
        val customEffect = effect?.takeIf { it.mode == PressMode.CUSTOM }
        val chosen = customEffect?.artwork ?: artwork
        val selected = chosen.copy(asset = temporary ?: chosen.asset, cache = null)
        require(selected.isReady)
        val base = if (effect != null && customEffect == null) artwork else saved
        val shared = base.cache?.takeIf { selected.sameRasterAs(base) }
        val previous = readPreview()
        var temporaryCache: ArtworkCache? = null
        try {
            if (temporary != null) writeAsset(temporary, staged)
            if (shared == null && selected.type != ArtworkType.SYSTEM && (customEffect != null || selected.hasContour)) {
                temporaryCache = render(scene, selected, staged)
            }
            val prepared = selected.copy(cache = shared ?: temporaryCache)
            val preview = PromptPreview(
                id, if (customEffect != null) artwork else prepared, scene, temporary, temporaryCache?.name,
                customEffect?.copy(artwork = prepared) ?: effect,
            )
            check(preferences.edit().putString(PromptPreview.KEY, preview.encode()).commit())
        } catch (failure: Exception) {
            temporary?.let { discardAsset(it) }
            temporaryCache?.let { discardAsset(it.name) }
            throw failure
        }
        previous?.let { discardPreviewFiles(it) }
        return id
    }

    fun endPreview(id: String) {
        worker.launch {
            runCatching {
                write {
                    val active = readPreview() ?: return@write
                    if (active.id != id) return@write
                    check(preferences.edit().remove(PromptPreview.KEY).commit())
                    discardPreviewFiles(active)
                }
            }.onFailure { Log.w("HyperFingerprint", "Unable to close fingerprint preview", it) }
        }
    }

    private suspend fun <T> write(action: suspend Connection.() -> T) = withContext(Dispatchers.IO) {
        writes.withLock { requireConnection().action() }
    }

    private fun requireConnection() = checkNotNull(connection) { "请先在 LSPosed 中启用模块" }

    private fun readConfig(prefs: SharedPreferences) =
        FingerprintConfig.decode(prefs.getString(FingerprintConfig.KEY, null))

    private fun Connection.readPreview() = PromptPreview.decode(preferences.getString(PromptPreview.KEY, null))

    private fun Connection.readSource(name: String): ByteArray =
        ParcelFileDescriptor.AutoCloseInputStream(service.openRemoteFile(name)).use { it.readArtworkBytes() }

    private suspend fun Connection.render(scene: Scene, artwork: Artwork, staged: ByteArray?): ArtworkCache =
        buildArtworkCache(app, scene, artwork, staged ?: artwork.asset?.let { readSource(it) }) { name, file ->
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(service.openRemoteFile(name)).use { output ->
                    file.inputStream().use { it.copyTo(output) }
                }
            } catch (failure: Exception) {
                discardAsset(name)
                throw failure
            }
        }

    private fun Connection.discardPreviewFiles(preview: PromptPreview) {
        preview.temporaryAsset?.let { discardAsset(it) }
        preview.temporaryCache?.let { discardAsset(it) }
    }

    private fun Connection.writeAsset(name: String, bytes: ByteArray) {
        ParcelFileDescriptor.AutoCloseOutputStream(service.openRemoteFile(name)).use { it.write(bytes) }
    }

    private fun Connection.publish(config: FingerprintConfig) {
        check(preferences.edit().putString(FingerprintConfig.KEY, config.encode()).commit()) { "保存失败" }
        mutableState.value = connectedState(config)
    }

    private fun Connection.replaceArtworkConfig(original: FingerprintConfig, updated: FingerprintConfig) {
        publish(updated)
        (original.assets() - updated.assets()).forEach { discardAsset(it) }
    }

    private fun connectedState(config: FingerprintConfig) =
        ProfileState(config, connected = true, automaticSafeMode = safety.tripTime(config) != 0L)

    private fun Connection.discardAsset(asset: String) {
        runCatching { service.deleteRemoteFile(asset) }
            .onFailure { Log.w("HyperFingerprint", "Unable to discard replaced artwork", it) }
    }
}

private fun Artwork.sameRasterAs(other: Artwork): Boolean =
    copy(offsetX = 0, offsetY = 0, cache = null) == other.copy(offsetX = 0, offsetY = 0, cache = null)
