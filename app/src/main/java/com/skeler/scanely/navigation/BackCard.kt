package com.skeler.scanely.navigation

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/*
 * The Claude app's back swipe, measured frame by frame on the S25 (2026-12-11) from scripted,
 * constant-speed swipes, and the app's taps built from the same poses so that every navigation
 * travels one path: a screen leaves to the right (Aside) and comes back from there, and the screen
 * beneath waits as a dimmed, rounded card left of centre. Figures are shares of the screen width W;
 * d is how far the finger has travelled from the edge it started at, over W.
 *
 * Back swipe:
 * - Peek, before the threshold: the screen being left follows the finger at about half its speed,
 *   shrinks a hair and darkens slightly. Nothing is drawn under it but the window colour.
 * - Past ENTER_AT it steps aside on the navigation spring while the screen beneath arrives as the
 *   card. Back under LEAVE_AT the two trade places again.
 * - With the finger still down the card drifts toward centre, shrinks slightly and grows more
 *   opaque the further the finger goes. Lifting it past the threshold grows the card to full screen.
 * Taps: opening a screen is that swipe played backwards (the new screen comes in from Aside while the
 * old one shrinks into the card); the back arrow plays it forwards.
 */
private const val ENTER_AT = 0.074f
private const val LEAVE_AT = 0.06f

private const val PEEK_FOLLOW = 0.57f
private const val PEEK_START = 0.026f
private const val PEEK_SHRINK = 0.108f
private const val PEEK_DARKEN = 1.62f

private const val CARD_SHIFT = -0.105f
private const val CARD_SHIFT_FOLLOW = 0.095f
private const val CARD_SCALE = 0.933f
private const val CARD_SCALE_FOLLOW = -0.032f
private const val CARD_ALPHA = 0.33f
private const val CARD_ALPHA_FOLLOW = 0.67f

/** A tap's or release's progress past which a screen counts as arrived and draws untouched. */
private const val SETTLED = 0.995f

/** The card's corners before it is scaled; on screen they measured 95 px (36 dp) at 0.92. */
private val CARD_CORNER = 40.dp

/** Where a screen sits: its shift (in widths), scale and opacity. */
private data class Pose(val shift: Float, val scale: Float, val alpha: Float)

private val Identity = Pose(0f, 1f, 1f)
private val Aside = Pose(0.5f, 0.92f, 0f)
private val CardStart = Pose(-0.13f, 0.95f, 0f)

private fun card(d: Float) = Pose(
    CARD_SHIFT + CARD_SHIFT_FOLLOW * d,
    CARD_SCALE + CARD_SCALE_FOLLOW * d,
    (CARD_ALPHA + CARD_ALPHA_FOLLOW * d).coerceAtMost(1f)
)

private fun peek(d: Float): Pose {
    val past = (d - PEEK_START).coerceAtLeast(0f)
    return Pose(PEEK_FOLLOW * past, 1f - PEEK_SHRINK * past, 1f)
}

private fun lerp(a: Pose, b: Pose, t: Float) =
    Pose(lerp(a.shift, b.shift, t), lerp(a.scale, b.scale, t), lerp(a.alpha, b.alpha, t))

/** What a screen is doing. */
private enum class Motion { Still, SwipeLeaving, SwipeBeneath, PushNew, PushOld, PopOld, PopRevealed }

/** The screen's part in the host's transition, read from its enter/exit states. */
private enum class HostRole { None, Leaving, Arriving }

// A screen also arrives from PostExit: a back tapped before a push settles lets the push finish, and
// the pop then brings the screen it covered back from there, still composed.
private fun hostRole(current: EnterExitState, target: EnterExitState): HostRole = when {
    target == EnterExitState.PostExit -> HostRole.Leaving
    target == EnterExitState.Visible && current != EnterExitState.Visible -> HostRole.Arriving
    else -> HostRole.None
}

/**
 * A back swipe moves the top of the stack and the screen just below it, nothing else: the host keeps
 * a screen that has already left composed until its transition ends, and a second swipe begun by then
 * must not take that one up again.
 */
// The screen beneath goes by the stack alone: a swipe begun while the last one unwinds finds it
// already Visible.
private fun swipeRole(step: Step): HostRole = when {
    step.role == HostRole.Leaving && step.top -> HostRole.Leaving
    step.target == EnterExitState.Visible && !step.top && step.inStack -> HostRole.Arriving
    else -> HostRole.None
}

/**
 * Lets a tap's two screens start together. The screen arriving can take several slow frames to
 * compose; the one leaving waits for its first frame, or its card would shrink, or step aside, over
 * an empty window first.
 */
internal class TapSync {
    /** When a screen arriving last drew its first frame, System.nanoTime(). */
    var lastArrival by mutableLongStateOf(0L)
        private set

    fun arrived() {
        lastArrival = System.nanoTime()
    }
}

/** How long the screen leaving waits for the one arriving before it moves anyway. */
private const val SYNC_WAIT_MS = 300L

// An arrival this recent counts: on a back the screen returning is already composed and can draw
// before the one leaving starts to wait; waiting for a later one held every back 300 ms.
private const val SYNC_RECENT_NANOS = 34_000_000L

private val NoGesture = MutableStateFlow<NavigationEventTransitionState>(NavigationEventTransitionState.Idle)

// Held through a stall like the old tap transitions: the frame that starts a push composes the whole
// new screen, and the frame the finger lifts on pops the back stack; a spring timed from before such
// a frame would open most of the way done.
private val navSpring = stallTolerant(spring<Float>(NAV_DAMPING, NAV_STIFFNESS, visibilityThreshold = 0.0005f))

/**
 * Draws [content] through every navigation: the Claude back swipe, and taps along the same path.
 * The host's own transitions only keep the two screens composed (see NavTransitions.kt); this reads
 * the live back gesture and the host's enter/exit states and moves the screen itself. [popping] tells
 * a tap's back arrow from a push.
 */
@Composable
internal fun AnimatedContentScope.BackCard(
    popping: () -> Boolean,
    sync: TapSync,
    top: State<Boolean>,
    inStack: State<Boolean>,
    content: @Composable () -> Unit
) {
    val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
    val gestures = remember(dispatcher) { dispatcher?.transitionState ?: NoGesture }
    // As snapshot state: snapshotFlow below only sees changes to state it read.
    val gesture = gestures.collectAsState()
    // A screen composed to arrive starts on its path from its first frame; left until the effect below
    // ran, it would flash in place for the frames a heavy screen takes to compose.
    val motion = remember {
        NavMotion(
            when {
                transition.currentState != EnterExitState.PreEnter -> Motion.Still
                gesture.value is NavigationEventTransitionState.InProgress -> Motion.SwipeBeneath
                popping() -> Motion.PopRevealed
                else -> Motion.PushNew
            }
        )
    }

    LaunchedEffect(gesture) {
        snapshotFlow {
            val event = (gesture.value as? NavigationEventTransitionState.InProgress)?.latestEvent
            val role = hostRole(transition.currentState, transition.targetState)
            Step(event, role, transition.currentState, transition.targetState, top.value, inStack.value, motion.width)
        }.collect { step -> motion.follow(step, popping(), sync, this) }
    }

    // The screen has arrived once nothing moves it, which is sooner than the host's long hold ends.
    val arrived = remember(motion) {
        derivedStateOf { motion.motion == Motion.Still && transition.targetState == EnterExitState.Visible }
    }
    val shape = remember { RoundedCornerShape(CARD_CORNER) }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    motion.width = size.width
                    val (pose, rounded) = motion.pose()
                    alpha = pose.alpha
                    // A layer's transform moves where the screen takes touches as well as where it is
                    // drawn; see drawWithCache below for the screen arriving.
                    if (motion.motion.inPlace) return@graphicsLayer
                    if (motion.motion.leaves && pose.alpha <= 0f) {
                        // Gone from view but kept composed by the host's hold: off the screen, or it
                        // would still catch the taps meant for the screen it uncovered.
                        translationX = size.width * 2
                        return@graphicsLayer
                    }
                    translationX = pose.shift * size.width
                    scaleX = pose.scale
                    scaleY = pose.scale
                    clip = rounded
                    this.shape = shape
                }
                .pointerInput(motion) {
                    // A screen on its way out takes no touches: a fast second tap meant for the
                    // screen arriving would otherwise land on it (Home's cards open pickers).
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (motion.motion.leaves) event.changes.forEach { it.consume() }
                        }
                    }
                }
                .drawWithCache {
                    val card = Path().apply {
                        addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache))
                    }
                    onDrawWithContent {
                        val screen = this
                        if (motion.motion.inPlace) {
                            // The screen arriving is only drawn on its path: its touches stay where it
                            // comes to rest, so a back arrow tapped as the screen returns is hit, not
                            // missed while the card still holds it a tenth of the width to the left.
                            val (pose, rounded) = motion.pose()
                            withTransform({
                                translate(left = pose.shift * size.width)
                                scale(pose.scale, pose.scale, center)
                            }) {
                                if (rounded) clipPath(card) { screen.drawContent() } else screen.drawContent()
                            }
                        } else {
                            drawContent()
                            val dim = motion.darkening()
                            if (dim > 0f) drawRect(Color.Black, alpha = dim)
                        }
                    }
                }
        ) { CompositionLocalProvider(LocalScreenArrived provides arrived) { content() } }
    }
}

private data class Step(
    val event: NavigationEvent?,
    val role: HostRole,
    val current: EnterExitState,
    val target: EnterExitState,
    val top: Boolean,
    val inStack: Boolean,
    val width: Float
)

private class NavMotion(initial: Motion) {
    /** What is drawn. It follows [intent] once the values for the new motion are reset, never before. */
    var motion by mutableStateOf(initial)
        private set

    /** What the screen is doing now, for the decisions below; [motion] catches up a frame later. */
    private var intent = initial
    var width by mutableStateOf(0f)

    /** Finger travel, how far the screen has stepped aside, and the card's growth on release. */
    private val travel = Animatable(0f)
    private val aside = Animatable(0f)
    private val release = Animatable(0f)

    /** A tap's progress along its path. */
    private val tap = Animatable(0f)

    private var fingerDown = false
    private var tapStarted = false
    private var tapJob: Job? = null

    /** Switches to [next] once [reset] has put its values where [next] starts. */
    private fun show(next: Motion, scope: CoroutineScope, reset: suspend () -> Unit) {
        intent = next
        scope.launch {
            reset()
            motion = next
        }
    }

    private fun settle(from: Motion) {
        if (intent != from) return
        intent = Motion.Still
        motion = Motion.Still
    }
    private var past = false

    /** After the finger lifts: whether the host went on with the pop, once known. */
    private var committed: Boolean? = null

    fun follow(step: Step, popping: Boolean, sync: TapSync, scope: CoroutineScope) {
        val event = step.event
        if (event != null) {
            // Every new gesture starts from the host's present transition: a swipe begun while the
            // last one is still settling must not keep that one's part.
            if (!fingerDown || !intent.isSwipe) {
                if (!startSwipe(step, scope)) return
            }
            fingerDown = true
            move(fingerTravel(event, step.width), scope)
            return
        }
        fingerDown = false
        when {
            // The host shows this screen and nothing else: whatever it was doing has been undone (a
            // back tapped before a push settled turns the transition round before the screen ever
            // left), so it goes back to rest rather than stay a card.
            step.current == EnterExitState.Visible && step.target == EnterExitState.Visible -> rest(step, sync, scope)
            intent.isSwipe -> lift(step, scope)
            !followStack(step, sync, scope) -> followTap(step, popping, sync, scope)
        }
    }

    /**
     * The stack leads, not the host: a back tapped while the push before it is still in the host's
     * hold is acted on by the host only ~300 ms later, by cutting the popped screen away in one
     * frame; until then it stayed on top and took the next back tap. True if this started a path.
     */
    private fun followStack(step: Step, sync: TapSync, scope: CoroutineScope): Boolean {
        when {
            !step.inStack && (intent == Motion.Still || intent == Motion.PushNew) ->
                startTap(Motion.PopOld, if (intent == Motion.PushNew) 1f - tap.value else 0f, sync, scope)
            step.top && intent == Motion.PushOld -> startTap(Motion.PopRevealed, 1f - tap.value, sync, scope)
            else -> return false
        }
        return true
    }

    private fun rest(step: Step, sync: TapSync, scope: CoroutineScope) {
        val back = intent.wayBack()
        // Popped for good: the host reports a screen it is about to cut away as shown, which is no undo.
        if (back == Motion.PushNew && !step.inStack) return
        if (back != null) {
            startTap(back, 1f - tap.value, sync, scope)
            return
        }
        // A swipe's card finishes only once the pop has happened: one revealed by a second swipe is
        // Visible all along. Arriving taps settle by themselves; a still screen has nothing to undo.
        if (intent == Motion.SwipeBeneath && step.top && committed != true) {
            committed = true
            goOn(beneath = true, scope)
        } else if (intent == Motion.SwipeLeaving && committed != false) {
            committed = false
            turnBack(scope)
        }
    }

    private fun startSwipe(step: Step, scope: CoroutineScope): Boolean {
        val next = when (swipeRole(step)) {
            // A sheet or an editor handling the swipe itself leaves the screen alone.
            HostRole.None -> return false
            HostRole.Leaving -> Motion.SwipeLeaving
            HostRole.Arriving -> Motion.SwipeBeneath
        }
        if (step.width <= 0f) return false
        // A tap's job still running would draw its path over the swipe's once it resumed.
        tapJob?.cancel()
        past = false
        committed = null
        show(next, scope) {
            travel.snapTo(0f)
            aside.snapTo(0f)
            release.snapTo(0f)
        }
        return true
    }

    private fun move(d: Float, scope: CoroutineScope) {
        scope.launch { travel.snapTo(d) }
        val nowPast = if (past) d >= LEAVE_AT else d >= ENTER_AT
        if (nowPast == past) return
        past = nowPast
        scope.launch { aside.animateTo(if (nowPast) 1f else 0f, navSpring) }
    }

    /**
     * The finger is up. Until the host acts the screen holds still: a pop makes the screen beneath
     * the top of the stack, a cancel turns the host's transition round. Only then does each go on.
     */
    private fun lift(step: Step, scope: CoroutineScope) {
        val beneath = intent == Motion.SwipeBeneath
        val goesOn = hostDecision(step, beneath) ?: return
        if (goesOn == committed) return
        committed = goesOn
        if (goesOn) goOn(beneath, scope) else turnBack(scope)
    }

    private fun goOn(beneath: Boolean, scope: CoroutineScope) {
        scope.launch { aside.animateTo(1f, navSpring) }
        if (!beneath) return
        scope.launch {
            release.animateTo(1f, navSpring) { if (value >= SETTLED) settle(Motion.SwipeBeneath) }
            settle(Motion.SwipeBeneath)
        }
    }

    private fun turnBack(scope: CoroutineScope) {
        scope.launch { aside.animateTo(0f, navSpring) }
        scope.launch {
            travel.animateTo(0f, navSpring)
            settle(Motion.SwipeLeaving)
        }
    }

    /** A tap's transition: which path this screen takes, and turning round if the tap is undone mid-way. */
    private fun followTap(step: Step, popping: Boolean, sync: TapSync, scope: CoroutineScope) {
        val wanted = tapPath(step, popping) ?: return
        if (wanted == intent && tapStarted) return
        // Arrived already: the host's hold keeps reporting it as entering for most of a second after
        // it looks settled, and any change to the stack then (a fast next tap) would replay the
        // arrival from its first, invisible pose; the screen beneath flashed through.
        if (wanted.arrives && intent == Motion.Still && tapStarted) return
        // Each path is another one reversed, so a screen turned round mid-way carries on from where it is.
        startTap(wanted, if (intent.reverses(wanted)) 1f - tap.value else 0f, sync, scope)
    }

    private fun startTap(wanted: Motion, from: Float, sync: TapSync, scope: CoroutineScope) {
        tapStarted = true
        val since = System.nanoTime() - SYNC_RECENT_NANOS
        intent = wanted
        // One job per tap path, the last one cancelled first: as two coroutines (reset, then animate)
        // a screen turned round mid-push kept drawing the push to its end, still on top.
        tapJob?.cancel()
        tapJob = scope.launch {
            tap.snapTo(from)
            motion = wanted
            if (wanted.arrives) {
                // Drawn once in its first pose: now both can go.
                withFrameNanos { }
                sync.arrived()
            } else if (from == 0f) {
                withTimeoutOrNull(SYNC_WAIT_MS) { snapshotFlow { sync.lastArrival }.first { it >= since } }
            }
            tap.animateTo(1f, navSpring) {
                // The spring is drawn done at SETTLED, but its padded span (NavTransitions.kt) runs a
                // quarter second on; the screen has arrived when it looks arrived.
                if (wanted.arrives && value >= SETTLED) settle(wanted)
            }
            if (wanted.arrives) settle(wanted)
        }
    }

    /** The pose to draw, and whether it is a rounded card. */
    fun pose(): Pair<Pose, Boolean> {
        val d = travel.value
        val p = tap.value
        return when (motion) {
            Motion.Still -> Identity to false
            Motion.SwipeLeaving -> lerp(peek(d), Aside, aside.value) to true
            Motion.SwipeBeneath -> {
                val card = lerp(CardStart, card(d), aside.value)
                arriving(lerp(card, Identity, release.value), release.value)
            }
            Motion.PushNew -> lerp(Aside, Identity, p) to (p < SETTLED)
            Motion.PushOld -> lerp(Identity, card(0f), p) to true
            Motion.PopOld -> lerp(Identity, Aside, p) to true
            Motion.PopRevealed -> arriving(lerp(card(0f), Identity, p), p)
        }
    }

    fun darkening(): Float =
        if (motion != Motion.SwipeLeaving) {
            0f
        } else {
            // The peek darkens only up to the threshold. A fast swipe reaches the app as one long
            // step, far past it, while the screen has yet to step aside: uncapped, that was a
            // near-black flash over the screen as it left.
            PEEK_DARKEN * (travel.value.coerceAtMost(ENTER_AT) - PEEK_START).coerceAtLeast(0f) * (1f - aside.value)
        }
}

/** True once the host has popped, false once it has cancelled, null while it has not yet acted. */
private fun hostDecision(step: Step, beneath: Boolean): Boolean? = when {
    beneath && step.top -> true
    beneath && step.target == EnterExitState.PostExit -> false
    beneath -> null
    !step.top -> true
    step.target == EnterExitState.Visible -> false
    else -> null
}

// The host lags the stack (see follow): a role it still reports from a transition the stack has
// already moved past is ignored. The top of the stack is never being covered, and a screen gone
// from it never arrives.
private fun tapPath(step: Step, popping: Boolean): Motion? = when (step.role) {
    HostRole.None -> null
    HostRole.Leaving -> leavingPath(step)
    HostRole.Arriving -> if (step.inStack) arrivingPath(popping) else null
}

// Still on the stack: pushed over. Gone from it: popped, and it stays on that path.
private fun leavingPath(step: Step): Motion? = when {
    step.top -> null
    step.inStack -> Motion.PushOld
    else -> Motion.PopOld
}

private fun arrivingPath(popping: Boolean) = if (popping) Motion.PopRevealed else Motion.PushNew

private val Motion.arrives get() = this == Motion.PushNew || this == Motion.PopRevealed

/** Drawn on its path but touched where it will rest: every screen on its way in. */
private val Motion.inPlace get() = arrives || this == Motion.SwipeBeneath

private val Motion.leaves get() = this == Motion.PushOld || this == Motion.PopOld || this == Motion.SwipeLeaving

private fun Motion.reverses(other: Motion) =
    (this == Motion.PushOld && other == Motion.PopRevealed) ||
        (this == Motion.PopRevealed && other == Motion.PushOld) ||
        (this == Motion.PushNew && other == Motion.PopOld) ||
        (this == Motion.PopOld && other == Motion.PushNew)

private fun fingerTravel(event: NavigationEvent, width: Float): Float = when (event.swipeEdge) {
    NavigationEvent.EDGE_LEFT -> event.touchX / width
    NavigationEvent.EDGE_RIGHT -> (width - event.touchX) / width
    // No finger (a key or a button driving the gesture): the progress is all there is.
    else -> event.progress
}.coerceIn(0f, 1f)

// Claude's card stays a shade see-through until the very end, then snaps opaque.
private fun arriving(pose: Pose, done: Float) =
    if (done >= SETTLED) Identity to false else pose to true

private val Motion.isSwipe get() = this == Motion.SwipeLeaving || this == Motion.SwipeBeneath

/** The path that undoes a leaving tap: pushed over comes back as revealed, popped comes back as new. */
private fun Motion.wayBack(): Motion? = when (this) {
    Motion.PushOld -> Motion.PopRevealed
    Motion.PopOld -> Motion.PushNew
    else -> null
}
