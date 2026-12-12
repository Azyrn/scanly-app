package com.skeler.scanely.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorizedFiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import kotlin.math.pow

val EaseOutExpo = Easing { fraction ->
    if (fraction == 1f) 1f else 1f - 2f.pow(-10f * fraction)
}

/*
 * Every navigation motion is drawn by BackCard.kt: the Claude app's back swipe, measured on the S25
 * (2026-12-11), and taps along the same path. One spring drives all of it (fitted from Claude's
 * recordings); it starts from rest, so a move eases in and settles without overshoot.
 */
internal const val NAV_DAMPING = 0.9f
internal const val NAV_STIFFNESS = 1200f

/*
 * NavHost's own transitions therefore change nothing on screen: they only keep both screens composed
 * while BackCard moves them, over a span long enough for its spring to settle (a back swipe plays the
 * rest of the span after the finger lifts). The same pair serves
 * a push, a pop and a back gesture, including one that interrupts a push.
 */
// Long, because only the screens' presence depends on it: the host's clock can jump hundreds of ms on
// the frame that composes a new screen, and a hold that ran out then would remove the screen beneath
// mid-motion. Arrival is BackCard's to say, not this hold's.
private const val HOLD_MS = 900
private val hold = tween<Float>(HOLD_MS, easing = LinearEasing)

// An alpha that stays 1 creates no animation at all, so the transition would last no time; a change
// of a thousandth is invisible and gives it its length.
private const val HOLD_ALPHA = 0.999f

fun navHoldEnter(): EnterTransition = fadeIn(hold, initialAlpha = HOLD_ALPHA)

fun navHoldExit(): ExitTransition = fadeOut(hold, targetAlpha = HOLD_ALPHA)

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
