package com.skeler.scanely.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.skeler.scanely.navigation.EaseOutExpo
import com.skeler.scanely.navigation.stallTolerant

/**
 * The body of a results screen, crossfading whenever [phase] changes: the wait, the result, a
 * failure. Swapped in a single frame, the spinner or skeleton blinked out and the text blinked in.
 *
 * The old view leaves quickly and the new one arrives with a short rise, so the change reads as the
 * result landing rather than as two screens trading places. The arrival is stall-tolerant: its
 * first frame composes the whole result, and a long text there would otherwise skip the fade's
 * start. The first phase shown does not animate; the screen's own slide brings it in.
 */
@Composable
fun <S> ResultPhaseContent(
    phase: S,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.(S) -> Unit
) {
    val rise = with(LocalDensity.current) { RISE.roundToPx() }
    AnimatedContent(
        targetState = phase,
        modifier = modifier,
        transitionSpec = { arrival(rise) },
        contentAlignment = Alignment.TopCenter,
        label = "ResultPhase"
    ) { shown ->
        Column(modifier = Modifier.fillMaxWidth()) { content(shown) }
    }
}

// No size transform: a body growing from a spinner to a page of text would otherwise animate its
// height through every frame of the fade, inside a scrolling column.
private fun <S> AnimatedContentTransitionScope<S>.arrival(rise: Int): ContentTransform =
    (
        fadeIn(stallTolerant(tween(ENTER_MS, easing = EaseOutExpo))) +
            slideInVertically(stallTolerant(tween(ENTER_MS, easing = EaseOutExpo))) { rise }
        ) togetherWith fadeOut(tween(EXIT_MS, easing = EaseOutExpo)) using null

private const val ENTER_MS = 260
private const val EXIT_MS = 120
private val RISE = 12.dp
