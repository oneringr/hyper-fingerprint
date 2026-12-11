package top.onering.hyperfingerprint.config

import org.json.JSONObject

enum class Scene { LOCKSCREEN, ALWAYS_ON, APP }

enum class ArtworkType {
    SYSTEM, MOTION, IMAGE, TEXT;

    val isMedia: Boolean get() = this == IMAGE || this == MOTION
}

enum class PressMode { SYSTEM, OFF, CUSTOM }

enum class ConfigurationLevel { SIMPLE, STANDARD, DETAILED }

data class PressEffect(
    val mode: PressMode = PressMode.SYSTEM,
    val artwork: Artwork = Artwork(type = ArtworkType.MOTION, scale = 250),
    val aboveIcon: Boolean = false,
) {
    internal fun encode() = JSONObject()
        .put("mode", mode.name)
        .put("artwork", artwork.encode())
        .put("aboveIcon", aboveIcon)

    companion object {
        fun defaultFor(scene: Scene) = PressEffect(if (scene == Scene.APP) PressMode.OFF else PressMode.SYSTEM)

        internal fun read(json: JSONObject?): PressEffect {
            if (json == null) return PressEffect()
            val mode = PressMode.entries.firstOrNull { it.name == json.optString("mode") }
                ?: return PressEffect()
            val aboveIcon = json.optBoolean("aboveIcon")
            val artwork = Artwork.read(json.optJSONObject("artwork")).takeIf { it.type.isMedia }
                ?: return PressEffect(mode, aboveIcon = aboveIcon)
            return PressEffect(mode, artwork, aboveIcon)
        }
    }
}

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
    val pressEffect: PressEffect? = null,
) {
    fun encode(): String = JSONObject()
        .put("id", id)
        .put("artwork", artwork.encode())
        .put("scene", scene.name)
        .put("temporaryAsset", temporaryAsset ?: "")
        .put("temporaryCache", temporaryCache ?: "")
        .put("pressEffect", pressEffect?.encode())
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
                pressEffect = json.optJSONObject("pressEffect")?.let(PressEffect::read),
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
        val FONT_RANGE = 8..160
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
    val app: Artwork = Artwork(),
    val lockscreenPress: PressEffect = PressEffect(),
    val alwaysOnPress: PressEffect = PressEffect(),
    val appPress: PressEffect = PressEffect.defaultFor(Scene.APP),
    val enabled: Boolean = true,
    val level: ConfigurationLevel = ConfigurationLevel.STANDARD,
    val allowSharedAppPress: Boolean = false,
    val safeMode: Boolean = false,
    val safeModeResetAt: Long = 0,
) {
    val managesPress: Boolean get() = enabled && level != ConfigurationLevel.SIMPLE

    fun iconSource(scene: Scene) = when (level) {
        ConfigurationLevel.SIMPLE -> Scene.LOCKSCREEN
        ConfigurationLevel.STANDARD -> if (scene == Scene.APP) Scene.LOCKSCREEN else scene
        ConfigurationLevel.DETAILED -> scene
    }

    fun activeArtwork(scene: Scene) = if (enabled) artwork(iconSource(scene)) else Artwork()

    fun artwork(scene: Scene) = when (scene) {
        Scene.LOCKSCREEN -> lockscreen
        Scene.ALWAYS_ON -> alwaysOn
        Scene.APP -> app
    }

    fun withArtwork(scene: Scene, artwork: Artwork) = when (scene) {
        Scene.LOCKSCREEN -> copy(lockscreen = artwork)
        Scene.ALWAYS_ON -> copy(alwaysOn = artwork)
        Scene.APP -> copy(app = artwork)
    }

    fun pressEffect(scene: Scene) = when (scene) {
        Scene.LOCKSCREEN -> lockscreenPress
        Scene.ALWAYS_ON -> alwaysOnPress
        Scene.APP -> appPress
    }

    fun activePress(scene: Scene) = when {
        !managesPress -> PressEffect()
        level == ConfigurationLevel.DETAILED -> pressEffect(scene)
        scene == Scene.APP && !allowSharedAppPress -> PressEffect(PressMode.OFF)
        else -> lockscreenPress
    }

    fun withPressEffect(scene: Scene, effect: PressEffect) = when (scene) {
        Scene.LOCKSCREEN -> copy(lockscreenPress = effect)
        Scene.ALWAYS_ON -> copy(alwaysOnPress = effect)
        Scene.APP -> copy(appPress = effect)
    }

    fun assets(): Set<String> =
        (Scene.entries.map(::artwork) + Scene.entries.map { pressEffect(it).artwork })
            .flatMap { listOfNotNull(it.asset, it.cache?.name) }.toSet()

    fun encode(): String = JSONObject()
        .put("lockscreen", lockscreen.encode())
        .put("alwaysOn", alwaysOn.encode())
        .put("app", app.encode())
        .put("lockscreenPress", lockscreenPress.encode())
        .put("alwaysOnPress", alwaysOnPress.encode())
        .put("appPress", appPress.encode())
        .put("enabled", enabled)
        .put("level", level.name)
        .put("allowSharedAppPress", allowSharedAppPress)
        .put("safeMode", safeMode)
        .put("safeModeResetAt", safeModeResetAt)
        .toString()

    companion object {
        const val GROUP = "appearance"
        const val KEY = "config"

        fun decode(value: String?): FingerprintConfig {
            if (value.isNullOrEmpty()) return FingerprintConfig()
            val json = JSONObject(value)
            val lockscreen = Artwork.read(json.optJSONObject("lockscreen"))
            val lockscreenPress = PressEffect.read(json.optJSONObject("lockscreenPress"))
            val legacyAppPress = json.optBoolean("appPressEnabled")
            return FingerprintConfig(
                lockscreen = if (json.optBoolean("lockscreenEnabled", true)) lockscreen else Artwork(),
                alwaysOn = if (json.optBoolean("alwaysOnEnabled", true)) {
                    Artwork.read(json.optJSONObject("alwaysOn"))
                } else Artwork(),
                app = if (json.optBoolean("appPromptEnabled", true)) {
                    json.optJSONObject("app")?.let(Artwork::read) ?: lockscreen
                } else Artwork(),
                lockscreenPress = lockscreenPress,
                alwaysOnPress = PressEffect.read(json.optJSONObject("alwaysOnPress")),
                appPress = json.optJSONObject("appPress")?.let(PressEffect::read)
                    ?: if (legacyAppPress) lockscreenPress else PressEffect.defaultFor(Scene.APP),
                enabled = json.optBoolean("enabled", true),
                level = ConfigurationLevel.entries.firstOrNull { it.name == json.optString("level") }
                    ?: ConfigurationLevel.DETAILED,
                allowSharedAppPress = json.optBoolean("allowSharedAppPress", legacyAppPress),
                safeMode = json.optBoolean("safeMode"),
                safeModeResetAt = json.optLong("safeModeResetAt"),
            )
        }
    }
}
