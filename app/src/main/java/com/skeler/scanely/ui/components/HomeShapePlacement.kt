package com.skeler.scanely.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.unit.toRect
import androidx.compose.ui.unit.toSize
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The home screen's measured parts, in px from the screen's top left: [header] is the wordmark, [cards] the
 * action cards and [pill] the extracts button below them, in their unscrolled places.
 */
internal data class HomeLayout(val screen: Size, val header: Rect, val cards: List<Rect>, val pill: Rect)

/** A preview's stand-in when this run has not shown home yet: the proportions of a 370x802 dp phone. */
internal fun typicalHomeLayout(width: Int, height: Int): HomeLayout {
    fun part(left: Float, top: Float, right: Float, bottom: Float) =
        Rect(left * width, top * height, right * width, bottom * height)
    return HomeLayout(
        screen = Size(width.toFloat(), height.toFloat()),
        header = part(left = 0.4f, top = 0.067f, right = 0.6f, bottom = 0.1f),
        cards = listOf(part(left = 0.07f, top = 0.21f, right = 0.93f, bottom = 0.85f)),
        pill = part(left = 0.22f, top = 0.87f, right = 0.78f, bottom = 0.93f)
    )
}

/**
 * Collects a [HomeLayout] as a screen lays out. Home's own ([isHome]) also goes to [latestHome], which outlives
 * the screen, so the Look & Feel preview shows the shapes where they are on this phone's home.
 */
internal class HomeLayoutRecorder(private val isHome: Boolean = false) {
    var layout by mutableStateOf(if (isHome) latestHome else null)
        private set

    private var root: LayoutCoordinates? = null
    private val cards = mutableMapOf<String, Rect>()
    private var header = Rect.Zero
    private var pill = Rect.Zero

    fun root(coordinates: LayoutCoordinates) {
        root = coordinates
        publish()
    }

    fun header(coordinates: LayoutCoordinates) {
        header = boundsOf(coordinates) ?: return
        publish()
    }

    /** [scrolled] px are added back, so scrolling does not move the shapes' places. */
    fun card(key: String, coordinates: LayoutCoordinates, scrolled: Int) {
        cards[key] = boundsOf(coordinates)?.translate(0f, scrolled.toFloat()) ?: return
        publish()
    }

    /** For a screen that is one long list: it counts as a single card from [coordinates]' top to the bottom edge. */
    fun everythingBelow(coordinates: LayoutCoordinates, scrolled: Int) {
        val first = boundsOf(coordinates)?.translate(0f, scrolled.toFloat()) ?: return
        val bottom = root?.size?.height?.toFloat() ?: return
        cards["list"] = first.copy(bottom = max(first.bottom, bottom))
        publish()
    }

    fun pill(coordinates: LayoutCoordinates, scrolled: Int) {
        pill = boundsOf(coordinates)?.translate(0f, scrolled.toFloat()) ?: return
        publish()
    }

    /** The cards that move up into its place publish the new layout; when the whole screen leaves, none do. */
    fun removeCard(key: String) {
        cards.remove(key)
    }

    /** In whole px: a screen transition leaves rounding noise that would count as a new layout every frame. */
    private fun boundsOf(coordinates: LayoutCoordinates): Rect? {
        val root = root?.takeIf { it.isAttached && coordinates.isAttached } ?: return null
        return root.localBoundingBoxOf(coordinates, clipBounds = false).roundToIntRect().toRect()
    }

    private fun publish() {
        val screen = root?.size?.toSize() ?: return
        if (header.isEmpty || cards.isEmpty()) return
        val measured = HomeLayout(screen, header, cards.values.toList(), pill)
        if (measured == layout) return
        layout = measured
        if (isHome) latestHome = measured
    }

    companion object {
        var latestHome by mutableStateOf<HomeLayout?>(null)
            private set
    }
}

/** A background shape: [size] is the width of the circle it turns in, [degrees] its resting turn. */
internal data class PlacedShape(val center: Offset, val size: Float, val degrees: Float)

/** Shape widths to try, as shares of the screen width, the largest first. */
private val WIDTH_SHARES = listOf(0.9f, 0.8f, 0.7f, 0.6f)

/** A shape wants this share of itself off-screen... */
private const val WANTED_HIDDEN = 0.4f

/** ...and may go up to this one; only a screen with no room for that hides more. */
private const val MOST_HIDDEN = 0.5f

/** Room kept to the cards and the wordmark, as a share of the screen width: near misses read as mistakes. */
private const val CLEARANCE_SHARE = 0.02f

/** A shape's centre stays within this many radii of its side edge, so it crosses that edge, never just touches it. */
private const val MAX_INSET_RADII = 0.7f

/** The lobes' outline encloses about the area of a circle this much smaller than the one their tips turn in. */
private const val MEAN_RADIUS = 0.94f

/** A corner with room for less than the rest of a shape gets none: that little reads as a stain. */
private const val TOO_HIDDEN = 0.8f

private const val TOP_RIGHT_DEGREES = 12f
private const val SECOND_DEGREES = -20f
private const val AREA_STRIPS = 64
private const val BISECTIONS = 16

/**
 * Two large shapes cropped by the screen's edges, one in the top right corner and one in the bottom left, or
 * in the top left when the space below the last card is too low for it.
 *
 * A shape lies wholly above the first card or below the last one. Full-width cards are too thin to ever hide
 * 40 % of a shape this size, so overlapping one always leaves scraps showing round it. The whole circle a
 * shape turns in keeps clear of the cards and the wordmark, so that holds at every angle. The pill lies in
 * front of the bottom shape, whose top stays to its left: a tip showing over the pill is a scrap too.
 *
 * On a very small or nearly square screen no shape at least 60 % wide fits that way with half of it showing;
 * the rules on cards, wordmark and width win, and more of the shape goes off-screen.
 */
internal fun placeHomeShapes(layout: HomeLayout): List<PlacedShape> {
    if (layout.screen.isEmpty() || layout.cards.isEmpty()) return emptyList()
    val topRight = layout.cornerCircle(top = true, right = true)
    val bottomLeft = layout.cornerCircle(top = false, right = false)
    val topLeft = layout.cornerCircle(top = true, right = false)
    // Opposite corners look calmer than two shapes crowding the wordmark.
    val second = if (bottomLeft.hidden <= TOO_HIDDEN) bottomLeft else topLeft
    return listOfNotNull(
        topRight.takeIf { it.hidden <= TOO_HIDDEN }
            ?.let { PlacedShape(it.center, it.radius * 2, TOP_RIGHT_DEGREES) },
        second.takeIf { it.hidden <= TOO_HIDDEN }
            ?.let { PlacedShape(it.center, it.radius * 2, SECOND_DEGREES) }
    )
}

/** [hidden] is the share of the shape that is off-screen. */
private class CornerCircle(val center: Offset, val radius: Float, val hidden: Float)

/** The largest circle that fits the corner with at most [MOST_HIDDEN] off-screen, else the smallest allowed. */
private fun HomeLayout.cornerCircle(top: Boolean, right: Boolean): CornerCircle {
    val candidates = WIDTH_SHARES.asSequence().map { cornerCircle(top, right, radius = screen.width * it / 2) }
    return candidates.firstOrNull { it.hidden <= MOST_HIDDEN } ?: candidates.last()
}

private fun HomeLayout.cornerCircle(top: Boolean, right: Boolean, radius: Float): CornerCircle {
    val clearance = screen.width * CLEARANCE_SHARE
    val centerY = if (top) {
        cards.minOf { it.top } - clearance - radius
    } else {
        cards.maxOf { it.bottom } + clearance + radius
    }
    fun at(inset: Float): CornerCircle {
        val center = Offset(if (right) screen.width - inset else inset, centerY)
        return CornerCircle(center, radius, hiddenShare(center, radius * MEAN_RADIUS, screen))
    }

    // The further in, the more of it shows: as far as the wordmark or the pill allows, then back out to the
    // wanted crop.
    val sideRoom = if (top) {
        val toHeaderRows = max(0f, max(header.top - centerY, centerY - header.bottom))
        (if (right) screen.width - header.right else header.left) - clearance - halfWidthAt(toHeaderRows, radius)
    } else {
        // At the pill's top edge the shape ends within the pill's round end.
        pill.left + pill.height / 2 - halfWidthAt(centerY - pill.top, radius)
    }
    var inner = min(MAX_INSET_RADII * radius, sideRoom)
    if (at(inner).hidden >= WANTED_HIDDEN) return at(inner)
    var outer = -radius
    repeat(BISECTIONS) {
        val middle = (outer + inner) / 2
        if (at(middle).hidden > WANTED_HIDDEN) outer = middle else inner = middle
    }
    return at(inner)
}

/** Half the width of a circle of [radius], [distance] above or below its centre. */
private fun halfWidthAt(distance: Float, radius: Float) = sqrt(max(0f, radius * radius - distance * distance))

/** The share of the circle's area outside [screen], from horizontal strips. */
private fun hiddenShare(center: Offset, radius: Float, screen: Size): Float {
    var whole = 0f
    var visible = 0f
    repeat(AREA_STRIPS) { strip ->
        val dy = radius * ((strip + 0.5f) / AREA_STRIPS * 2 - 1)
        val half = sqrt(radius * radius - dy * dy)
        whole += 2 * half
        if (abs(center.y + dy - screen.height / 2) < screen.height / 2) {
            visible += max(0f, min(screen.width, center.x + half) - max(0f, center.x - half))
        }
    }
    return 1 - visible / whole
}
