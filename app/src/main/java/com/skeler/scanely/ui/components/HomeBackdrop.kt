@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.skeler.scanely.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.toPath
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.skeler.scanely.settings.domain.model.HomeBackdropStyle
import com.skeler.scanely.ui.theme.GestureDefaults
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** One full drift cycle, as in Mornye's rewind backdrop. */
private const val LOOP_SECONDS = 24.0

private const val TAU = 2 * PI

/** The width the sizes below are drawn for; a narrower box (the settings previews) scales them down. */
private val REFERENCE_WIDTH = 400.dp

/** Large forms in every style: a light wash of the scheme colour. */
private const val WASH_ALPHA = 0.07f

/** Small forms that stand out: the primary colour, stronger. */
private const val ACCENT_ALPHA = 0.3f

/**
 * The slowly moving background behind the home screen in the chosen [style]. It moves only while its
 * screen is resumed, and stays still when the system turns animations off.
 *
 * Every style is built from [DriftLayer]s: each form rasterises once into a texture, and a frame only
 * moves, turns and scales those textures. That costs the GPU next to nothing, so it runs at the display's
 * full rate; redrawing the forms every frame cost 9-13 ms a frame and had to be held to 30 Hz.
 */
@Composable
fun HomeBackdrop(style: HomeBackdropStyle, modifier: Modifier = Modifier) {
    if (style == HomeBackdropStyle.Off) return
    val seconds = rememberAmbientSeconds()
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.fillMaxSize()) {
        val stage = Stage(
            width = constraints.maxWidth.toFloat(),
            height = constraints.maxHeight.toFloat(),
            unit = min(1f, maxWidth / REFERENCE_WIDTH) * LocalDensity.current.density,
            seconds = seconds
        )
        when (style) {
            HomeBackdropStyle.Shapes -> DriftingShapes(stage, scheme)
            HomeBackdropStyle.Aurora -> AuroraGlows(stage, scheme)
            HomeBackdropStyle.Waves -> Swells(stage, scheme)
            HomeBackdropStyle.Off -> Unit
        }
    }
}

/** The box a backdrop fills, in px; [unit] is px per design dp; [t] runs one [LOOP_SECONDS] cycle per 2π. */
private class Stage(val width: Float, val height: Float, val unit: Float, private val seconds: State<Double>) {
    val t: Double get() = seconds.value * TAU / LOOP_SECONDS
}

/**
 * Frame time in seconds, updated every frame while resumed. Frame time is shared by every backdrop, so the
 * home screen and the previews move in step and none restarts from the same pose.
 */
@Composable
private fun rememberAmbientSeconds(): State<Double> {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val seconds = remember { mutableDoubleStateOf(System.nanoTime() / 1e9) }
    LaunchedEffect(lifecycle) {
        if (GestureDefaults.reducedMotion(context)) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) seconds.doubleValue = withFrameNanos { it } / 1e9
        }
    }
    return seconds
}

/** Where a [DriftLayer]'s full-size drawing goes this frame: its centre in px, its turn and its scale. */
private class Placement(val centerX: Float, val centerY: Float, val degrees: Float = 0f, val scale: Float = 1f)

/**
 * A drawing of [width] x [height] px that rasterises once into an offscreen texture at [resolution] of
 * that size (soft forms lose nothing at half or quarter size, and the texture is four or sixteen times
 * smaller). [motion] runs every frame and only places the texture, which never redraws it. [draw] draws
 * in full-size px.
 */
@Composable
private fun DriftLayer(
    width: Float,
    height: Float,
    resolution: Float,
    motion: GraphicsLayerScope.() -> Placement,
    draw: DrawScope.() -> Unit
) {
    val density = LocalDensity.current
    val boxWidth = with(density) { (width * resolution).toDp() }
    val boxHeight = with(density) { (height * resolution).toDp() }
    Box(
        Modifier
            .wrapContentSize(Alignment.TopStart, unbounded = true)
            .requiredSize(boxWidth, boxHeight)
            .graphicsLayer {
                val place = motion()
                // The layer turns and scales about its centre; this puts that centre where the full-size
                // drawing's centre belongs.
                translationX = place.centerX - width * resolution / 2
                translationY = place.centerY - height * resolution / 2
                rotationZ = place.degrees
                scaleX = place.scale / resolution
                scaleY = place.scale / resolution
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawBehind { scale(resolution, resolution, pivot = Offset.Zero) { draw() } }
    )
}

/** A shape on its own orbit, after Mornye's rewind backdrop; positions are Flutter-style alignments. */
private class DriftingShape(
    val polygon: RoundedPolygon,
    val sizeDp: Float,
    val alignX: Float,
    val alignY: Float,
    val orbitXDp: Float,
    val orbitYDp: Float,
    val speed: Double,
    val spin: Double,
    val accent: Boolean
)

private val DRIFTING_SHAPES = listOf(
    DriftingShape(MaterialShapes.SoftBurst, 340f, 1.6f, -1.1f, 18f, 14f, 1.0, 0.25, accent = false),
    DriftingShape(MaterialShapes.Cookie12Sided, 260f, -1.7f, 1.15f, 14f, 20f, 1.3, -0.2, accent = false),
    DriftingShape(MaterialShapes.Cookie9Sided, 96f, 0.95f, 0.72f, 10f, 16f, 2.0, 0.6, accent = true),
    DriftingShape(MaterialShapes.SoftBurst, 56f, -0.85f, -0.55f, 12f, 8f, 1.7, -0.8, accent = true)
)

/** A margin round each shape keeps its tips off the texture's edge, which is not antialiased once turned. */
private const val SHAPE_MARGIN = 0.02f

/** Mornye's rewind shapes: each drifts round its orbit, turns slowly and breathes 5 %. */
@Composable
private fun DriftingShapes(stage: Stage, scheme: ColorScheme) {
    DRIFTING_SHAPES.forEach { shape ->
        val path = remember(shape) { shape.polygon.toPath().asComposePath() }
        val color = scheme.primary.copy(alpha = if (shape.accent) ACCENT_ALPHA else WASH_ALPHA)
        val side = shape.sizeDp * stage.unit
        val box = side * (1 + 2 * SHAPE_MARGIN)
        DriftLayer(
            width = box,
            height = box,
            // The large washes are faint enough for half size; the accents keep a crisp edge.
            resolution = if (shape.accent) 1f else 0.5f,
            motion = {
                val t = stage.t
                Placement(
                    centerX = (shape.alignX + 1) / 2 * (stage.width - side) + side / 2 +
                        (sin(t * shape.speed) * shape.orbitXDp * stage.unit).toFloat(),
                    centerY = (shape.alignY + 1) / 2 * (stage.height - side) + side / 2 +
                        (cos(t * shape.speed) * shape.orbitYDp * stage.unit).toFloat(),
                    degrees = Math.toDegrees((t * shape.spin) % TAU).toFloat(),
                    scale = (1 + 0.05 * sin(t * shape.speed * 2)).toFloat()
                )
            }
        ) {
            val margin = side * SHAPE_MARGIN
            // The polygon is normalised to a unit square; this makes it [side] wide.
            translate(margin, margin) {
                scale(side, side, pivot = Offset.Zero) { drawPath(path, color) }
            }
        }
    }
}

/** A glow of [radius] stage widths whose centre follows [x], [y] (fractions of the stage) over t. */
private class Glow(
    val color: Color,
    val radius: Float,
    val x: (Double) -> Double,
    val y: (Double) -> Double,
    val breath: Double
)

/** Three soft glows in the scheme's accents, wandering on slow Lissajous paths and breathing 5 %. */
@Composable
private fun AuroraGlows(stage: Stage, scheme: ColorScheme) {
    val glows = listOf(
        Glow(scheme.primary, 0.8f, { 0.15 + 0.12 * sin(it) }, { 0.12 + 0.06 * cos(it * 1.3) }, 1.0),
        Glow(scheme.tertiary, 0.72f, { 0.9 + 0.1 * sin(it * 0.8 + 2) }, { 0.48 + 0.08 * cos(it * 1.1) }, 1.7),
        Glow(scheme.secondary, 0.85f, { 0.3 + 0.14 * cos(it * 0.9 + 1) }, { 0.92 + 0.05 * sin(it * 1.2) }, 1.4)
    )
    glows.forEach { glow ->
        val diameter = 2 * glow.radius * stage.width
        DriftLayer(
            width = diameter,
            height = diameter,
            // A gradient this soft looks the same from a quarter-size texture.
            resolution = 0.25f,
            motion = {
                val t = stage.t
                Placement(
                    centerX = (glow.x(t) * stage.width).toFloat(),
                    centerY = (glow.y(t) * stage.height).toFloat(),
                    scale = (1 + 0.05 * sin(t * glow.breath)).toFloat()
                )
            }
        ) {
            val center = Offset(diameter / 2, diameter / 2)
            // The glow fades to nothing at its rim, so its centre carries three washes for the same
            // overall weight as the other styles.
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(glow.color.copy(alpha = WASH_ALPHA * 3), Color.Transparent),
                    center,
                    diameter / 2
                ),
                radius = diameter / 2,
                center = center
            )
        }
    }
}

/**
 * A swell resting at [base] (fraction of the stage height), [length] stage widths long, scrolling [pace]
 * lengths per cycle; [phase] offsets its crest and bob so the three never line up.
 */
private class Swell(
    val color: Color,
    val base: Float,
    val amplitudeDp: Float,
    val length: Float,
    val pace: Double,
    val phase: Double
)

/**
 * Three layered swells along the bottom, each scrolling at its own pace (one flows back) and bobbing
 * gently, so they pass over one another with depth. A swell's crest repeats every length, so a strip one
 * length wider than the stage scrolls forever without a seam.
 */
@Composable
private fun Swells(stage: Stage, scheme: ColorScheme) {
    val swells = listOf(
        Swell(scheme.tertiary, base = 0.74f, amplitudeDp = 22f, length = 1.4f, pace = 1.0, phase = 0.0),
        Swell(scheme.primary, base = 0.8f, amplitudeDp = 18f, length = 1.1f, pace = -1.4, phase = 2.0),
        Swell(scheme.primary, base = 0.87f, amplitudeDp = 14f, length = 0.8f, pace = 2.0, phase = 4.0)
    )
    swells.forEach { swell ->
        val amplitude = swell.amplitudeDp * stage.unit
        val length = swell.length * stage.width
        // Room above the rest line for the highest crest and the bob, and below for the bob.
        val crest = amplitude * 1.7f
        val stripWidth = stage.width + length
        val stripHeight = (1 - swell.base) * stage.height + crest + amplitude
        val path = remember { Path() }
        val color = swell.color.copy(alpha = WASH_ALPHA)
        DriftLayer(
            width = stripWidth,
            height = stripHeight,
            // A soft, faint fill: half size is indistinguishable.
            resolution = 0.5f,
            motion = {
                val t = stage.t
                // At pace 1 one length scrolls by per cycle; the strip jumps back one length unseen.
                val scrolled = ((t / TAU * swell.pace * length) % length + length) % length
                val bob = (0.25 * amplitude * sin(t * 0.5 + swell.phase)).toFloat()
                Placement(
                    centerX = (stripWidth / 2 - scrolled).toFloat(),
                    centerY = swell.base * stage.height - crest + bob + stripHeight / 2
                )
            }
        ) {
            val k = TAU / length
            val step = 4f * stage.unit
            path.reset()
            path.moveTo(0f, stripHeight)
            var x = 0f
            while (true) {
                val wave = sin(k * x + swell.phase) + 0.35 * sin(2 * k * x + swell.phase * 1.7)
                path.lineTo(x, crest + amplitude * wave.toFloat())
                if (x >= stripWidth) break
                x = min(x + step, stripWidth)
            }
            path.lineTo(stripWidth, stripHeight)
            path.close()
            drawPath(path, color)
        }
    }
}
