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
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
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

internal class ArtworkChanged : IllegalStateException("配置已变化，请重试")

class ProfileStore(private val app: Application) {
    private data class Connection(val service: XposedService, val preferences: SharedPreferences)

    private val worker = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val writes = Mutex()
    private val renders = Semaphore(1)
    private var previewRequest: String? = null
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
                    val owner = try {
                        val prefs = service.getRemotePreferences(FingerprintConfig.GROUP)
                        writes.withLock {
                            val config = readConfig(prefs)
                            Connection(service, prefs).also {
                                connection = it
                                previewRequest = null
                                mutableState.value = connectedState(config)
                            } to config
                        }
                    } catch (failure: Exception) {
                        Log.w("HyperFingerprint", "Unable to read LSPosed configuration", failure)
                        return@launch
                    }
                    val (connected, config) = owner
                    for (scene in Scene.entries) {
                        val old = config.artwork(scene)
                        if (old.isReady && old.type != ArtworkType.SYSTEM && old.hasContour && old.cache == null) {
                            try {
                                saveMedia(scene, old, null, migration = connected)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: ArtworkChanged) {
                                // The user replaced this artwork while its old cache was generated.
                            } catch (failure: Exception) {
                                Log.w("HyperFingerprint", "Unable to update $scene artwork cache", failure)
                            }
                        }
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
        requireConnection().openSource(name).use { it.readArtworkBytes() }
    }

    suspend fun updateConfig(edit: (FingerprintConfig) -> FingerprintConfig) = write {
        val updated = edit(readConfig(preferences))
        publish(updated)
    }

    suspend fun setSafeMode(enabled: Boolean) = updateConfig { config ->
        if (enabled) config.copy(safeMode = true)
        else config.copy(safeMode = false, safeModeResetAt = maxOf(System.currentTimeMillis(), safety.tripTime(config)))
    }

    suspend fun save(scene: Scene, artwork: Artwork, staged: ByteArray?) =
        saveMedia(scene, artwork, staged)

    suspend fun savePressEffect(scene: Scene, effect: PressEffect, staged: ByteArray?) {
        if (effect.mode == PressMode.CUSTOM) {
            require(effect.artwork.type.isMedia)
            saveMedia(scene, effect.artwork, staged, effect)
        } else {
            updateConfig { config ->
                config.withPressEffect(scene, effect.copy(artwork = config.pressEffect(scene).artwork))
            }
        }
    }

    suspend fun resetPressEffect(scene: Scene) = replaceConfig { config ->
        config.withPressEffect(scene, PressEffect.defaultFor(scene))
    }

    private suspend fun saveMedia(
        scene: Scene, artwork: Artwork, staged: ByteArray?,
        effect: PressEffect? = null, migration: Connection? = null,
    ) = withContext(Dispatchers.IO) {
        val (original, files) = write {
            val config = readConfig(preferences)
            val previous = if (effect == null) config.artwork(scene) else config.pressEffect(scene).artwork
            if (migration != null && (this !== migration || previous != artwork)) return@write null
            config to prepareFiles(config, artwork, staged, previous, needsCache = true)
        } ?: return@withContext

        files.use {
            val prepared = files.generate(scene)
            val unused = write {
                files.checkConnection(this)
                val current = readConfig(preferences)
                val matches = if (effect == null) {
                    current.artwork(scene).withoutCache() == original.artwork(scene).withoutCache()
                } else {
                    current.pressEffect(scene) == original.pressEffect(scene)
                }
                if (!matches) throw ArtworkChanged()
                files.checkReferences(current, prepared)
                val updated = if (effect == null) current.withArtwork(scene, prepared)
                    else current.withPressEffect(scene, effect.copy(artwork = prepared))
                val unused = unusedFiles(current, updated)
                publish(updated)
                files.published = true
                unused
            }
            unused.forEach { files.owner.discardAsset(it) }
        }
    }

    suspend fun beginPreview(scene: Scene, artwork: Artwork, staged: ByteArray?) =
        beginPreview(scene, artwork, staged, null, false)

    suspend fun beginPressPreview(scene: Scene, shared: Boolean, effect: PressEffect, staged: ByteArray?) =
        beginPreview(scene, null, staged, effect, shared)

    private suspend fun beginPreview(
        scene: Scene, draft: Artwork?, staged: ByteArray?, effect: PressEffect?, shared: Boolean,
    ): String {
        val id = UUID.randomUUID().toString()
        try {
            return withContext(Dispatchers.IO) {
                val custom = effect?.takeIf { it.mode == PressMode.CUSTOM }
                val (original, icon, files) = write {
                    val config = readConfig(preferences)
                    checkPreviewEnabled(config, effect)
                    val icon = draft ?: config.activeArtwork(scene).takeIf { it.isReady } ?: Artwork()
                    val chosen = custom?.artwork ?: icon
                    val saved = when {
                        custom != null -> config.pressEffect(if (shared) Scene.LOCKSCREEN else scene).artwork
                        effect != null -> icon
                        else -> config.artwork(scene)
                    }
                    val files = prepareFiles(config, chosen, staged, saved, custom != null || chosen.hasContour)
                    previewRequest = id
                    Triple(config, icon, files)
                }
                files.use {
                    val prepared = files.generate(scene)
                    val preview = PromptPreview(
                        id, if (custom != null) icon else prepared, scene, files.newAsset, files.newCache?.name,
                        custom?.copy(artwork = prepared) ?: effect,
                    )
                    val unused = write {
                        files.checkConnection(this)
                        val current = readConfig(preferences)
                        checkPreviewEnabled(current, effect)
                        if (previewRequest != id || current.level != original.level ||
                            (custom != null && current.activeArtwork(scene) != original.activeArtwork(scene))
                        ) throw ArtworkChanged()
                        files.checkReferences(current, prepared)
                        val before = readPreview().references()
                        val unused = before - current.assets() - preview.references()
                        check(preferences.edit().putString(PromptPreview.KEY, preview.encode()).commit())
                        files.published = true
                        unused
                    }
                    unused.forEach { files.owner.discardAsset(it) }
                }
                id
            }
        } catch (cancelled: CancellationException) {
            endPreview(id)
            throw cancelled
        }
    }

    fun endPreview(id: String) {
        worker.launch {
            runCatching {
                val (owner, unused) = write {
                    if (previewRequest == id) previewRequest = null
                    val active = readPreview()?.takeIf { it.id == id } ?: return@write this to emptySet()
                    val unused = active.references() - readConfig(preferences).assets()
                    check(preferences.edit().remove(PromptPreview.KEY).commit())
                    this to unused
                }
                unused.forEach { owner.discardAsset(it) }
            }.onFailure { Log.w("HyperFingerprint", "Unable to close fingerprint preview", it) }
        }
    }

    private fun checkPreviewEnabled(config: FingerprintConfig, effect: PressEffect?) {
        if (!config.enabled || config.safeMode || safety.tripTime(config) != 0L ||
            (effect != null && config.level == ConfigurationLevel.SIMPLE)
        ) throw ArtworkChanged()
    }

    private fun Connection.prepareFiles(
        config: FingerprintConfig, artwork: Artwork, staged: ByteArray?, base: Artwork, needsCache: Boolean,
    ): MediaFiles {
        val newAsset = staged?.let { "asset_${UUID.randomUUID()}" }
        val selected = artwork.copy(asset = newAsset ?: artwork.asset, cache = null)
        require(selected.isReady) { "请先选择素材或输入文字" }
        if (newAsset == null && selected.asset?.let { it !in config.assets() } == true) throw ArtworkChanged()
        val retained = base.cache?.takeIf { selected.sameRasterAs(base) }
        val render = needsCache && selected.type != ArtworkType.SYSTEM && retained == null
        // Hold an open descriptor across encoding so another commit can remove its old file safely.
        val source = selected.asset?.takeIf { render && staged == null }?.let { openSource(it) }
        return MediaFiles(this, selected.copy(cache = retained), newAsset, staged, source, render)
    }

    private inner class MediaFiles(
        val owner: Connection, val artwork: Artwork, val newAsset: String?, val staged: ByteArray?,
        val source: InputStream?, val render: Boolean,
    ) : AutoCloseable {
        var published = false
        var newCache: ArtworkCache? = null
            private set

        suspend fun generate(scene: Scene): Artwork {
            if (render) {
                newCache = renders.withPermit {
                    buildArtworkCache(app, scene, artwork, staged ?: source?.readArtworkBytes()) { name, file ->
                        owner.upload(name) { output -> file.inputStream().use { it.copyInChunks(output) } }
                    }
                }
            }
            if (newAsset != null) {
                owner.upload(newAsset) { output -> checkNotNull(staged).inputStream().copyInChunks(output) }
            }
            return artwork.copy(cache = artwork.cache ?: newCache)
        }

        fun checkConnection(actual: Connection) {
            if (owner !== actual) throw ArtworkChanged()
        }

        fun checkReferences(config: FingerprintConfig, prepared: Artwork) {
            val existing = config.assets()
            if ((prepared.asset != newAsset && prepared.asset?.let { it !in existing } == true) ||
                (prepared.cache != newCache && prepared.cache?.name?.let { it !in existing } == true)
            ) throw ArtworkChanged()
        }

        override fun close() {
            try {
                source?.close()
            } finally {
                if (!published) {
                    newAsset?.let { owner.discardAsset(it) }
                    newCache?.name?.let { owner.discardAsset(it) }
                }
            }
        }
    }

    private suspend fun Connection.upload(name: String, copy: suspend (OutputStream) -> Unit) {
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(service.openRemoteFile(name)).use { copy(it) }
        } catch (failure: Throwable) {
            discardAsset(name)
            throw failure
        }
    }

    private suspend fun InputStream.copyInChunks(output: OutputStream) {
        val job = currentCoroutineContext()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            job.ensureActive()
            val count = read(buffer)
            if (count < 0) return
            output.write(buffer, 0, count)
        }
    }

    private suspend fun replaceConfig(edit: (FingerprintConfig) -> FingerprintConfig) = withContext(Dispatchers.IO) {
        val (owner, unused) = write {
            val current = readConfig(preferences)
            val updated = edit(current)
            val unused = unusedFiles(current, updated)
            publish(updated)
            this to unused
        }
        unused.forEach { owner.discardAsset(it) }
    }

    private suspend fun <T> write(action: Connection.() -> T) = withContext(Dispatchers.IO) {
        writes.withLock {
            ensureActive()
            requireConnection().action()
        }
    }

    private fun requireConnection() = checkNotNull(connection) { "请先在 LSPosed 中启用模块" }

    private fun readConfig(prefs: SharedPreferences) =
        FingerprintConfig.decode(prefs.getString(FingerprintConfig.KEY, null))

    private fun Connection.readPreview() = PromptPreview.decode(preferences.getString(PromptPreview.KEY, null))

    private fun Connection.openSource(name: String): InputStream =
        ParcelFileDescriptor.AutoCloseInputStream(service.openRemoteFile(name))

    private fun Connection.publish(config: FingerprintConfig) {
        check(preferences.edit().putString(FingerprintConfig.KEY, config.encode()).commit()) { "保存失败" }
        mutableState.value = connectedState(config)
    }

    private fun Connection.unusedFiles(original: FingerprintConfig, updated: FingerprintConfig) =
        original.assets() - updated.assets() - readPreview().references()

    private fun connectedState(config: FingerprintConfig) =
        ProfileState(config, connected = true, automaticSafeMode = safety.tripTime(config) != 0L)

    private fun Connection.discardAsset(asset: String) {
        runCatching { service.deleteRemoteFile(asset) }
            .onFailure { Log.w("HyperFingerprint", "Unable to discard replaced artwork", it) }
    }
}

private fun Artwork.sameRasterAs(other: Artwork): Boolean =
    copy(offsetX = 0, offsetY = 0, cache = null) == other.copy(offsetX = 0, offsetY = 0, cache = null)

private fun Artwork.withoutCache() = copy(cache = null)

private fun PromptPreview?.references(): Set<String> = if (this == null) emptySet() else setOfNotNull(
    temporaryAsset, temporaryCache, artwork.asset, artwork.cache?.name,
    pressEffect?.artwork?.asset, pressEffect?.artwork?.cache?.name,
)
