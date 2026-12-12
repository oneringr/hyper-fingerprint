package top.onering.hyperfingerprint.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset

private val pageSlide = tween<IntOffset>(
    durationMillis = 280,
    easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f),
)

// Keep the outgoing controls at full color while only the new page accepts input.
private val outgoingPage = Modifier.clearAndSetSemantics {}.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }
}

@Composable
internal fun <T> SlidingPages(
    selected: T,
    order: (T) -> Int,
    label: String,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    AnimatedContent(
        targetState = selected,
        modifier = modifier.fillMaxSize().clipToBounds(),
        transitionSpec = {
            val forward = order(targetState) > order(initialState)
            val direction = if (forward) SlideDirection.Start else SlideDirection.End
            slideIntoContainer(direction, pageSlide) togetherWith slideOutOfContainer(direction, pageSlide)
        },
        label = label,
    ) { visible ->
        Box(if (visible == selected) Modifier else outgoingPage) {
            content(visible)
        }
    }
}
