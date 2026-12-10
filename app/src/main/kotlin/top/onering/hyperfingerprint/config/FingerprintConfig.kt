package top.onering.hyperfingerprint.config

import org.json.JSONObject

enum class Scene { LOCKSCREEN, ALWAYS_ON }

enum class ArtworkType { SYSTEM, MOTION, IMAGE, TEXT }

data class ArtworkEffect(val enabled: Boolean, val size: Int, val color: Int) {
    val opacity: Int get() = ((color ushr 24) * 100 + 127) / 255

    fun withOpacity(percent: Int) = copy(color = (color and 0xFFFFFF) or (percent.toAlpha() shl 24))

    internal fun encode() = JSONObject().put("enabled", enabled).put("size", size).put("color", color)

    internal fun read(json: JSONObject?, range: IntRange): ArtworkEffect = if (json == null) this else copy(
        enabled = json.optBoolean("enabled", enabled),
        size = json.optInt("size", size).coerceIn(range),
        color = json.optInt("color", color),
    )
}

internal fun Int.toAlpha() = (this * 255 + 50) / 100

data class ArtworkCache(val name: String, val density: Int) {
    internal fun encode() = JSONObject().put("name", name).put("density", density)

    companion object {
        internal val NAME = Regex("render_[a-f0-9-]{36}")

        internal fun read(json: JSONObject?): ArtworkCache? {
            val name = json?.optString("name")?.takeIf(NAME::matches) ?: return null
            val density = json.optInt("density").takeIf { it > 0 } ?: return null
            return ArtworkCache(name, density)
        }
    }
}

data class PromptPreview(
    val id: String,
    val artwork: Artwork,
    val scene: Scene,
    val temporaryAsset: String?,
    val temporaryCache: String?,
) {
    fun encode(): String = JSONObject()
        .put("id", id)
        .put("artwork", artwork.encode())
        .put("scene", scene.name)
        .put("temporaryAsset", temporaryAsset ?: "")
        .put("temporaryCache", temporaryCache ?: "")
        .toString()

    companion object {
        const val KEY = "promptPreview"

        fun decode(value: String?): PromptPreview? {
            if (value.isNullOrEmpty()) return null
            val json = JSONObject(value)
            return PromptPreview(
                id = json.getString("id"),
                artwork = Artwork.read(json.getJSONObject("artwork")),
                scene = Scene.valueOf(json.getString("scene")),
                temporaryAsset = json.optString("temporaryAsset").takeIf(Artwork.ASSET_NAME::matches),
                temporaryCache = json.optString("temporaryCache").takeIf(ArtworkCache.NAME::matches),
            )
        }
    }
}

data class Artwork(
    val type: ArtworkType = ArtworkType.SYSTEM,
    val asset: String? = null,
    val text: String = "",
    val scale: Int = 100,
    val fontSize: Int = 24,
    val color: Int = -1,
    val offsetX: Int = 0,
    val offsetY: Int = 0,
    val opacity: Int = 100,
    val border: ArtworkEffect = DEFAULT_BORDER,
    val glow: ArtworkEffect = DEFAULT_GLOW,
    val cache: ArtworkCache? = null,
) {
    val isReady: Boolean
        get() = when (type) {
            ArtworkType.SYSTEM -> true
            ArtworkType.TEXT -> text.isNotBlank()
            ArtworkType.IMAGE, ArtworkType.MOTION -> asset != null
        }

    internal fun encode() = JSONObject()
        .put("type", type.name)
        .put("asset", asset ?: "")
        .put("text", text)
        .put("scale", scale)
        .put("fontSize", fontSize)
        .put("color", color)
        .put("offsetX", offsetX)
        .put("offsetY", offsetY)
        .put("opacity", opacity)
        .put("border", border.encode())
        .put("glow", glow.encode())
        .put("cache", cache?.encode())

    companion object {
        const val MAX_TEXT = 32
        val SCALE_RANGE = 25..300
        val FONT_RANGE = 12..48
        val OFFSET_RANGE = -96..96
        val OPACITY_RANGE = 0..100
        val BORDER_RANGE = 1..16
        val GLOW_RANGE = 1..32
        val DEFAULT_BORDER = ArtworkEffect(false, 2, -1)
        val DEFAULT_GLOW = ArtworkEffect(false, 10, 0xBF4D9FFF.toInt())
        val ASSET_NAME = Regex("asset_[a-f0-9-]{36}")

        fun read(json: JSONObject?): Artwork {
            if (json == null) return Artwork()
            return Artwork(
                type = ArtworkType.entries.firstOrNull { it.name == json.optString("type") }
                    ?: ArtworkType.SYSTEM,
                asset = json.optString("asset").takeIf(ASSET_NAME::matches),
                text = json.optString("text").take(MAX_TEXT * 2).replace('\n', ' ').replace('\r', ' '),
                scale = json.optInt("scale", 100).coerceIn(SCALE_RANGE),
                fontSize = json.optInt("fontSize", 24).coerceIn(FONT_RANGE),
                color = json.optInt("color", -1),
                offsetX = json.optInt("offsetX").coerceIn(OFFSET_RANGE),
                offsetY = json.optInt("offsetY").coerceIn(OFFSET_RANGE),
                opacity = json.optInt("opacity", 100).coerceIn(OPACITY_RANGE),
                border = DEFAULT_BORDER.read(json.optJSONObject("border"), BORDER_RANGE),
                glow = DEFAULT_GLOW.read(json.optJSONObject("glow"), GLOW_RANGE),
                cache = ArtworkCache.read(json.optJSONObject("cache")),
            )
        }
    }
}

data class FingerprintConfig(
    val lockscreen: Artwork = Artwork(),
    val alwaysOn: Artwork = Artwork(),
    val lockscreenEnabled: Boolean = true,
    val alwaysOnEnabled: Boolean = true,
    val appPromptEnabled: Boolean = true,
) {
    fun artwork(scene: Scene) = when (scene) {
        Scene.LOCKSCREEN -> lockscreen
        Scene.ALWAYS_ON -> alwaysOn
    }

    fun withArtwork(scene: Scene, artwork: Artwork) = when (scene) {
        Scene.LOCKSCREEN -> copy(lockscreen = artwork)
        Scene.ALWAYS_ON -> copy(alwaysOn = artwork)
    }

    fun assets(): Set<String> = setOfNotNull(lockscreen.asset, alwaysOn.asset, lockscreen.cache?.name, alwaysOn.cache?.name)

    fun encode(): String = JSONObject()
        .put("lockscreen", lockscreen.encode())
        .put("alwaysOn", alwaysOn.encode())
        .put("lockscreenEnabled", lockscreenEnabled)
        .put("alwaysOnEnabled", alwaysOnEnabled)
        .put("appPromptEnabled", appPromptEnabled)
        .toString()

    companion object {
        const val GROUP = "appearance"
        const val KEY = "config"

        fun decode(value: String?): FingerprintConfig {
            if (value.isNullOrEmpty()) return FingerprintConfig()
            val json = JSONObject(value)
            return FingerprintConfig(
                lockscreen = Artwork.read(json.optJSONObject("lockscreen")),
                alwaysOn = Artwork.read(json.optJSONObject("alwaysOn")),
                lockscreenEnabled = json.optBoolean("lockscreenEnabled", true),
                alwaysOnEnabled = json.optBoolean("alwaysOnEnabled", true),
                appPromptEnabled = json.optBoolean("appPromptEnabled", true),
            )
        }
    }
}
