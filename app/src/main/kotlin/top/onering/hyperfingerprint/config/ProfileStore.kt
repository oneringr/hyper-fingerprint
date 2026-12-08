package top.onering.hyperfingerprint.config

import android.app.Application
import android.content.SharedPreferences
import android.os.ParcelFileDescriptor
import android.util.Log
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class FingerprintApplication : Application() {
    val profiles = ProfileStore()

    override fun onCreate() {
        super.onCreate()
        profiles.connect()
    }
}

data class ProfileState(
    val config: FingerprintConfig = FingerprintConfig(),
    val connected: Boolean = false,
)

class ProfileStore {
    private data class Connection(val service: XposedService, val preferences: SharedPreferences)

    private val worker = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val writes = Mutex()
    private val mutableState = MutableStateFlow(ProfileState())
    val state = mutableState.asStateFlow()
    @Volatile private var connection: Connection? = null

    fun connect() {
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(service: XposedService) {
                worker.launch {
                    writes.withLock {
                        runCatching {
                            val prefs = service.getRemotePreferences(FingerprintConfig.GROUP)
                            val config = readConfig(prefs)
                            connection = Connection(service, prefs)
                            mutableState.value = ProfileState(config, connected = true)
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
        ParcelFileDescriptor.AutoCloseInputStream(requireConnection().service.openRemoteFile(name)).use {
            it.readArtworkBytes()
        }
    }

    suspend fun updateSwitches(edit: (FingerprintConfig) -> FingerprintConfig) = write {
        val updated = edit(readConfig(preferences))
        publish(updated)
    }

    suspend fun save(scene: Scene, artwork: Artwork, staged: ByteArray?) = write {
        val original = readConfig(preferences)
        val newAsset = staged?.let { "asset_${UUID.randomUUID()}" }
        val updatedArtwork = if (newAsset == null) artwork else artwork.copy(asset = newAsset)
        require(updatedArtwork.isReady) { "请先选择素材或输入文字" }
        val updated = original.withArtwork(scene, updatedArtwork)
        try {
            if (newAsset != null) {
                writeAsset(newAsset, staged)
            }
            publish(updated)
        } catch (failure: Exception) {
            if (newAsset != null) discardAsset(newAsset)
            throw failure
        }
        val replaced = original.artwork(scene).asset
        if (replaced != null && replaced !in updated.assets()) discardAsset(replaced)
    }

    suspend fun beginPreview(scene: Scene, artwork: Artwork, staged: ByteArray?, originalColor: Int, maximumColor: Int) =
        write {
            val id = UUID.randomUUID().toString()
            val temporary = staged?.let { "asset_$id" }
            val selected = if (temporary == null) artwork else artwork.copy(asset = temporary)
            require(selected.isReady)
            val preview = PromptPreview(id, selected, scene, originalColor, maximumColor, temporary)
            val previous = readPreview()
            try {
                if (temporary != null) writeAsset(temporary, staged)
                check(preferences.edit().putString(PromptPreview.KEY, preview.encode()).commit())
            } catch (failure: Exception) {
                temporary?.let { discardAsset(it) }
                throw failure
            }
            previous?.temporaryAsset?.let { discardAsset(it) }
            id
        }

    fun endPreview(id: String) {
        worker.launch {
            runCatching {
                write {
                    val active = readPreview() ?: return@write
                    if (active.id != id) return@write
                    check(preferences.edit().remove(PromptPreview.KEY).commit())
                    active.temporaryAsset?.let { discardAsset(it) }
                }
            }.onFailure { Log.w("HyperFingerprint", "Unable to close fingerprint preview", it) }
        }
    }

    private suspend fun <T> write(action: Connection.() -> T) = withContext(Dispatchers.IO) {
        writes.withLock { requireConnection().action() }
    }

    private fun requireConnection() = checkNotNull(connection) { "请先在 LSPosed 中启用模块" }

    private fun readConfig(prefs: SharedPreferences) =
        FingerprintConfig.decode(prefs.getString(FingerprintConfig.KEY, null))

    private fun Connection.readPreview() = PromptPreview.decode(preferences.getString(PromptPreview.KEY, null))

    private fun Connection.writeAsset(name: String, bytes: ByteArray) {
        ParcelFileDescriptor.AutoCloseOutputStream(service.openRemoteFile(name)).use { it.write(bytes) }
    }

    private fun Connection.publish(config: FingerprintConfig) {
        check(preferences.edit().putString(FingerprintConfig.KEY, config.encode()).commit()) { "保存失败" }
        mutableState.value = ProfileState(config, connected = true)
    }

    private fun Connection.discardAsset(asset: String) {
        runCatching { service.deleteRemoteFile(asset) }
            .onFailure { Log.w("HyperFingerprint", "Unable to discard replaced artwork", it) }
    }
}
