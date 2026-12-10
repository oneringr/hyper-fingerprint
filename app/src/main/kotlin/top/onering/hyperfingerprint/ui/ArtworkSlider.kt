package top.onering.hyperfingerprint.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.LayoutDirection
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

@Composable
internal fun ArtworkSlider(
    value: Int,
    range: IntRange,
    enabled: Boolean,
    modifier: Modifier,
    onChange: (Int) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val signed = range.first < 0 && range.last > 0
    val track = if (signed) {
        Modifier.centeredTrack(
            value = value.coerceIn(range),
            range = range,
            background = if (enabled) colors.sliderBackground else colors.disabledSecondary,
            fill = if (enabled) colors.primary else colors.disabledPrimarySlider,
        )
    } else Modifier
    // Let Miuix handle the thumb, gestures, accessibility and edge haptics.
    val sliderColors = if (signed) {
        SliderDefaults.sliderColors(
            foregroundColor = Color.Transparent,
            disabledForegroundColor = Color.Transparent,
            backgroundColor = Color.Transparent,
            disabledBackgroundColor = Color.Transparent,
        )
    } else SliderDefaults.sliderColors()

    Slider(
        value = value.toFloat(),
        onValueChange = { onChange(it.roundToInt()) },
        modifier = modifier.then(track),
        enabled = enabled,
        valueRange = range.first.toFloat()..range.last.toFloat(),
        colors = sliderColors,
    )
}

private fun Modifier.centeredTrack(value: Int, range: IntRange, background: Color, fill: Color) = drawBehind {
    val radius = size.height / 2f
    val corner = CornerRadius(radius)
    drawRoundRect(background, cornerRadius = corner)
    if (value == 0) return@drawBehind

    val travel = (size.width - size.height).coerceAtLeast(0f)
    val direction = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
    val pixelsPerUnit = direction * travel / (range.last - range.first)
    val start = if (direction > 0) radius else size.width - radius
    val zero = start - range.first * pixelsPerUnit
    val thumb = zero + value * pixelsPerUnit
    val left = minOf(zero, thumb)
    val right = maxOf(zero, thumb)
    clipRect(left = if (thumb < zero) 0f else zero, right = if (thumb < zero) zero else size.width) {
        drawRoundRect(
            fill,
            topLeft = Offset(left - radius, 0f),
            size = Size(right - left + size.height, size.height),
            cornerRadius = corner,
        )
    }
}
