// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Adapted from the Miuix v0.9.5-rc04 About page effect for the Android settings screen.
package top.onering.hyperfingerprint.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.cos
import kotlin.math.sin
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurBlendMode
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.material.RuntimeShader
import top.yukonga.miuix.kmp.material.asBrush
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun MiuixSettingsBackground(dark: Boolean, active: Boolean, content: @Composable (LayerBackdrop?) -> Unit) {
    val surface = MiuixTheme.colorScheme.surface
    val effect = remember(dark) {
        if (isRuntimeShaderSupported()) runCatching { AboutBackgroundEffect(dark) }.getOrNull() else null
    }
    val backdrop = if (effect != null) rememberLayerBackdrop() else null
    var motionEnabled by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        motionEnabled = ValueAnimator.areAnimatorsEnabled()
        onPauseOrDispose { motionEnabled = false }
    }
    val playing = active && motionEnabled && effect != null
    var seconds by remember { mutableFloatStateOf(0f) }
    val colorStage = remember(dark) { Animatable(0f) }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        val start = withFrameNanos { it }
        val offset = seconds
        var lastFrame = start
        while (isActive) {
            val now = withFrameNanos { it }
            if (now - lastFrame < 32_000_000L) continue
            lastFrame = now
            seconds = offset + (now - start) / 1_000_000_000f
        }
    }
    LaunchedEffect(playing, dark) {
        if (!playing) return@LaunchedEffect
        while (isActive) {
            delay(if (dark) 4_000L else 2_500L)
            colorStage.animateTo(colorStage.value.toInt() + 1f, spring(dampingRatio = 0.9f, stiffness = 35f))
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Spacer(
            Modifier.matchParentSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                .drawWithCache {
                    effect?.setSize(size.width, size.height)
                    onDrawBehind {
                        drawRect(surface)
                        if (effect != null) {
                            effect.update(seconds, colorStage.value)
                            drawRect(effect.brush)
                        }
                    }
                },
        )
        content(backdrop)
    }
}

@Composable
internal fun settingsTitleTint(backdrop: LayerBackdrop?, dark: Boolean): Modifier {
    if (backdrop == null) return Modifier
    val blend = remember(dark) {
        if (dark) {
            listOf(
                BlendColorEntry(Color(0xE6A1A1A1), BlurBlendMode.ColorDodge),
                BlendColorEntry(Color(0x4DE6E6E6), BlurBlendMode.LinearLight),
                BlendColorEntry(Color(0xFF1AF500), BlurBlendMode.Lab),
            )
        } else {
            listOf(
                BlendColorEntry(Color(0xCC4A4A4A), BlurBlendMode.ColorBurn),
                BlendColorEntry(Color(0xFF4F4F4F), BlurBlendMode.LinearLight),
                BlendColorEntry(Color(0xFF1AF200), BlurBlendMode.Lab),
            )
        }
    }
    return Modifier.textureBlur(
        backdrop = backdrop,
        shape = RoundedCornerShape(16.dp),
        blurRadius = 100f,
        colors = BlurDefaults.blurColors(blendColors = blend),
        contentBlendMode = BlendMode.DstIn,
    )
}

private class AboutBackgroundEffect(dark: Boolean) {
    private val shader = RuntimeShader(OS3_BG_FRAG)
    val brush = shader.asBrush()
    private val pointOffset = if (dark) 0.4f else 0.2f
    private val points = floatArrayOf(0.8f, 0.2f, 1f, 0.8f, 0.9f, 1f, 0.2f, 0.9f, 1f, 0.2f, 0.2f, 1f)
    private val pointBuffer = FloatArray(8)
    private val colorBuffer = FloatArray(16)
    private var lastTime = Float.NaN
    private var lastStage = Float.NaN
    private val palettes = if (dark) {
        arrayOf(
            floatArrayOf(.20f, .06f, .88f, .4f, .30f, .14f, .55f, .5f, .00f, .64f, .96f, .5f, .11f, .16f, .83f, .4f),
            floatArrayOf(.07f, .15f, .79f, .5f, .62f, .21f, .67f, .5f, .06f, .25f, .84f, .5f, .00f, .20f, .78f, .5f),
            floatArrayOf(.58f, .30f, .74f, .4f, .27f, .18f, .60f, .5f, .66f, .26f, .62f, .5f, .12f, .16f, .70f, .6f),
        )
    } else {
        arrayOf(
            floatArrayOf(1f, .90f, .94f, 1f, 1f, .84f, .89f, 1f, .97f, .73f, .82f, 1f, .64f, .65f, .98f, 1f),
            floatArrayOf(.58f, .74f, 1f, 1f, 1f, .90f, .93f, 1f, .74f, .76f, 1f, 1f, .97f, .77f, .84f, 1f),
            floatArrayOf(.98f, .86f, .90f, 1f, .60f, .73f, .98f, 1f, .92f, .93f, 1f, 1f, .56f, .69f, 1f, 1f),
        )
    }

    init {
        shader.setFloatUniform("uTranslateY", 0f)
        shader.setFloatUniform("uNoiseScale", 1.5f)
        shader.setFloatUniform("uPointRadiusMulti", 1f)
        shader.setFloatUniform("uAlphaMulti", 1f)
        shader.setFloatUniform("uPoints", points)
        shader.setFloatUniform("uLightOffset", if (dark) 0f else 0.1f)
        shader.setFloatUniform("uSaturateOffset", if (dark) 0.17f else 0.2f)
    }

    fun setSize(width: Float, height: Float) {
        if (width <= 0f || height <= 0f) return
        shader.setFloatUniform("uResolution", width, height)
        val span = if (width <= height) 0.8f else width / height
        shader.setFloatUniform("uBound", 0f, 0.6f - span / 2f, 1f, span)
    }

    fun update(time: Float, stage: Float) {
        if (lastTime != time) {
            for (point in 0 until 4) {
                val y = points[point * 3 + 1]
                val x = points[point * 3] + sin(time + y) * pointOffset
                pointBuffer[point * 2] = x
                pointBuffer[point * 2 + 1] = y + cos(time + x) * pointOffset
            }
            shader.setFloatUniform("uAnimTime", time)
            shader.setFloatUniform("uPointsAnim", pointBuffer)
            lastTime = time
        }
        if (lastStage != stage) {
            val index = stage.toInt()
            val fraction = stage - index
            val start = paletteAt(index)
            val end = paletteAt(index + 1)
            for (component in colorBuffer.indices) {
                colorBuffer[component] = start[component] + (end[component] - start[component]) * fraction
            }
            shader.setFloatUniform("uColors", colorBuffer)
            lastStage = stage
        }
    }

    private fun paletteAt(index: Int) = palettes[when (index % 4) {
        1 -> 0
        3 -> 2
        else -> 1
    }]
}
