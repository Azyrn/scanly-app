package com.skeler.scanely.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorizedFiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.unit.IntOffset
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import kotlin.math.pow

val EaseOutExpo = Easing { fraction ->
    if (fraction == 1f) 1f else 1f - 2f.pow(-10f * fraction)
}

// Shared axis X where only the screen on top fades: the incoming one on a push, the outgoing one on
// a pop (NavHost draws the pushed screen above the one it covers). The screen underneath stays
// opaque. If both fade, there is a stretch where neither covers the window and the root background
// dominates the frame (a white flash in the light theme), held for as long as a predictive-back
// finger is down. The fade uses an ease-out so the change shows in the first frames.
// 250 ms, under the 300 ms UI ceiling: screens change tens of times a session.
private const val AXIS_DURATION_MS = 250
private const val FADE_DURATION_MS = 140

// Partial width so motion suggests edge without full viewport travel.
private const val AXIS_DISTANCE_FRACTION = 0.30f

private fun axisDistance(fullWidth: Int): Int =
    (fullWidth * AXIS_DISTANCE_FRACTION).toInt()

private val axisSlide = tween<IntOffset>(AXIS_DURATION_MS, easing = EaseOutExpo)
private val topFade = tween<Float>(FADE_DURATION_MS, easing = EaseOutExpo)
private val tapSlide = StallTolerant(axisSlide)
private val tapFade = StallTolerant(topFade)

fun gallerySlideEnter(): EnterTransition = slideInHorizontally(
    animationSpec = tapSlide,
    initialOffsetX = { axisDistance(it) }
) + fadeIn(animationSpec = tapFade)

fun gallerySlideExit(): ExitTransition = slideOutHorizontally(
    animationSpec = tapSlide,
    targetOffsetX = { -axisDistance(it) }
)

/*
 * NavHost hands AnimatedContent a new transition lambda on every composition, but AnimatedContent
 * keeps the lambda it had when the current push began and asks it again when a back gesture
 * retargets that push before it has settled. That old lambda still sees "no back gesture", so it
 * answers with the push motion: the screen being left slides out to the left, stays opaque, and
 * holds there for as long as the finger is down. The back stack is read live, so it tells the
 * truth: in a real push the top entry is the incoming screen, and during a back gesture it is
 * still the outgoing one.
 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.isBackGestureOverPush(
    navController: NavController
): Boolean = initialState.id != targetState.id &&
    navController.currentBackStackEntry?.id == initialState.id

fun AnimatedContentTransitionScope<NavBackStackEntry>.pushEnter(
    navController: NavController
): EnterTransition =
    if (isBackGestureOverPush(navController)) galleryPredictivePopEnter() else gallerySlideEnter()

fun AnimatedContentTransitionScope<NavBackStackEntry>.pushExit(
    navController: NavController
): ExitTransition =
    if (isBackGestureOverPush(navController)) galleryPredictivePopExit() else gallerySlideExit()

fun galleryPopEnter(): EnterTransition = popEnter(tapSlide)

fun galleryPopExit(): ExitTransition = popExit(tapSlide, tapFade)

private fun popEnter(slide: FiniteAnimationSpec<IntOffset>): EnterTransition =
    slideInHorizontally(animationSpec = slide, initialOffsetX = { -axisDistance(it) })

private fun popExit(
    slide: FiniteAnimationSpec<IntOffset>,
    fade: FiniteAnimationSpec<Float>
): ExitTransition =
    slideOutHorizontally(animationSpec = slide, targetOffsetX = { axisDistance(it) }) +
        fadeOut(animationSpec = fade)

/*
 * NavHost starts the transition clock on the frame that first composes and measures the incoming
 * screen, 30-60 ms on this app's screens (Settings: a 40 ms frame, 30 ms of it measuring the
 * list). The frame after it lands that far into the motion, so it visibly starts part of the way
 * through: measured over 12 taps at 0.7x animator scale, 8 showed their first frame already
 * 86-96 % of the way there, because this ease-out curve front-loads its motion.
 *
 * This spec holds every step of the clock to at most one 60 Hz frame while the motion is in its
 * first stretch, so a stall there delays the curve instead of skipping it. Later dropped frames
 * advance the clock as usual. The declared duration covers the largest total delay so the
 * transition does not end, and snap, before the delayed curve does.
 */
private const val MAX_STEP_MS = 17L
private const val HOLD_WINDOW_MS = 120L

// Play time runs at 1/animator-scale of wall time, so at 0.7x a 141 ms first frame (Results, debug
// build, 2026-12-06) is a 202 ms step: a 150 ms cap would still show the push 76 % done.
private const val MAX_DELAY_MS = 250L

/** [spec], with its first stretch held back through a stall instead of skipped; see above. */
fun <T> stallTolerant(spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> = StallTolerant(spec)

private class StallTolerant<T>(private val inner: FiniteAnimationSpec<T>) : FiniteAnimationSpec<T> {
    override fun <V : AnimationVector> vectorize(
        converter: TwoWayConverter<T, V>
    ): VectorizedFiniteAnimationSpec<V> = VectorizedStallTolerant(inner.vectorize(converter))

    override fun equals(other: Any?): Boolean = other is StallTolerant<*> && other.inner == inner

    override fun hashCode(): Int = inner.hashCode()
}

private class VectorizedStallTolerant<V : AnimationVector>(
    private val inner: VectorizedFiniteAnimationSpec<V>
) : VectorizedFiniteAnimationSpec<V> {
    private var lastPlayTimeNanos = 0L
    private var delayNanos = 0L

    private fun delayed(playTimeNanos: Long): Long {
        if (playTimeNanos < lastPlayTimeNanos) {
            // A restart or a seek backwards: nothing held so far applies to it.
            lastPlayTimeNanos = 0L
            delayNanos = 0L
        }
        val step = playTimeNanos - lastPlayTimeNanos
        // The window is judged by where the clock stood before this step: judged after it, a first
        // frame longer than the window itself was never held, and the motion appeared finished.
        if (step > MAX_STEP_NANOS && lastPlayTimeNanos - delayNanos < HOLD_WINDOW_NANOS) {
            delayNanos = (delayNanos + step - MAX_STEP_NANOS).coerceAtMost(MAX_DELAY_NANOS)
        }
        lastPlayTimeNanos = playTimeNanos
        return (playTimeNanos - delayNanos).coerceAtLeast(0L)
    }

    override fun getValueFromNanos(
        playTimeNanos: Long,
        initialValue: V,
        targetValue: V,
        initialVelocity: V
    ): V = inner.getValueFromNanos(delayed(playTimeNanos), initialValue, targetValue, initialVelocity)

    override fun getVelocityFromNanos(
        playTimeNanos: Long,
        initialValue: V,
        targetValue: V,
        initialVelocity: V
    ): V = inner.getVelocityFromNanos(
        delayed(playTimeNanos),
        initialValue,
        targetValue,
        initialVelocity
    )

    override fun getDurationNanos(initialValue: V, targetValue: V, initialVelocity: V): Long =
        inner.getDurationNanos(initialValue, targetValue, initialVelocity) + MAX_DELAY_NANOS

    private companion object {
        const val NANOS_PER_MS = 1_000_000L
        const val MAX_STEP_NANOS = MAX_STEP_MS * NANOS_PER_MS
        const val HOLD_WINDOW_NANOS = HOLD_WINDOW_MS * NANOS_PER_MS
        const val MAX_DELAY_NANOS = MAX_DELAY_MS * NANOS_PER_MS
    }
}

/*
 * Navigation 2.10 pops through a separate pair of transitions when the pop came from a back
 * gesture rather than from a tap, and defaults them to the platform's scale-the-screen-into-a-card
 * animation. Left in place, that default replaces the motion above with one nobody wrote, and the
 * same screen animates one way from its toolbar button and another way from a swipe.
 *
 * The gesture is given the same pop motion, so there is exactly one pop animation in the app, on the
 * plain tweens: a finger seeks the play time, so a jump there is the user's, not a stall. The
 * swipe edge is deliberately ignored: the shared axis has a direction of travel that belongs to
 * the navigation, not to which side of the screen the finger started on.
 */

fun galleryPredictivePopEnter(): EnterTransition = popEnter(axisSlide)

fun galleryPredictivePopExit(): ExitTransition = popExit(axisSlide, topFade)
