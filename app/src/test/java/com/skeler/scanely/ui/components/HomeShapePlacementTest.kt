@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.skeler.scanely.ui.components

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks the real outlines at many angles, not the circles the placement reasons with. */
class HomeShapePlacementTest {

    private data class Screen(val width: Float, val height: Float, val statusBar: Float = 24f) {
        override fun toString() = "${width.toInt()}x${height.toInt()}dp"
    }

    private val phones = listOf(Screen(393f, 873f, 34f), Screen(412f, 915f, 34f))

    /** Too short or too square for a 60 % wide shape to show half of itself clear of the cards. */
    private val tightScreens = listOf(
        Screen(370f, 802f, 34f),
        Screen(360f, 640f),
        Screen(600f, 960f),
        Screen(673f, 841f, 34f),
        Screen(852f, 883f, 34f)
    )
    private val screens = phones + tightScreens

    /**
     * The home screen in dp as HomeScreen.kt lays it out, checked against the SM-S947B (370x802dp, status
     * bar 34dp): cards 165-682, pill 701-742, wordmark 148-229.
     */
    private fun homeLayout(screen: Screen, cardCount: Int = 6, navigationBar: Float = 20f): HomeLayout {
        val (width, height, statusBar) = screen
        val room = height - statusBar - TOP_BAR - navigationBar
        val compact = room < 620f
        val gap = if (compact) 8f else 14f
        val cardHeight = if (compact) 62.6f else 74.6f
        val topPadding = if (compact) 8f else 14f
        val used = topPadding + QUESTION + cardCount * cardHeight + PILL + (cardCount + 1) * gap + BOTTOM_PADDING
        var y = statusBar + TOP_BAR + topPadding + QUESTION + gap + max(0f, room - used) / 5
        val cards = List(cardCount) {
            Rect(24f, y, width - 24f, y + cardHeight).also { y += cardHeight + gap }
        }
        val pill = Rect(width / 2 - 104f, y, width / 2 + 104f, y + PILL)
        val wordmark = Rect(width / 2 - 41f, statusBar + 14f, width / 2 + 41f, statusBar + 50f)
        return HomeLayout(Size(width, height), wordmark, cards, pill)
    }

    private fun layouts() = screens.flatMap { screen ->
        listOf(
            screen to homeLayout(screen),
            screen to homeLayout(screen, cardCount = 5),
            screen to homeLayout(screen, navigationBar = 48f)
        )
    }

    /** The outlines of both drawn shapes, turned [turn] degrees from rest. */
    private fun outlines(layout: HomeLayout, turn: Float): List<List<Offset>> =
        placeHomeShapes(layout).mapIndexed { index, placed ->
            val polygon = HOME_SHAPES[index]
            val angle = Math.toRadians((placed.degrees + turn).toDouble())
            val scale = placed.size * polygon.turningScale()
            polygon.cubics.flatMap { cubic ->
                (0 until 8).map { step ->
                    val t = step / 8f
                    val s = 1 - t
                    fun bezier(a: Float, b: Float, c: Float, d: Float) =
                        s * s * s * a + 3 * s * s * t * b + 3 * s * t * t * c + t * t * t * d

                    val x = bezier(cubic.anchor0X, cubic.control0X, cubic.control1X, cubic.anchor1X) - polygon.centerX
                    val y = bezier(cubic.anchor0Y, cubic.control0Y, cubic.control1Y, cubic.anchor1Y) - polygon.centerY
                    placed.center + Offset(
                        (x * cos(angle) - y * sin(angle)).toFloat() * scale,
                        (x * sin(angle) + y * cos(angle)).toFloat() * scale
                    )
                }
            }
        }

    private fun List<Offset>.area() =
        abs(indices.sumOf { i -> this[i].let { a -> this[(i + 1) % size].let { b -> (a.x * b.y - b.x * a.y).toDouble() } } }) / 2

    /** The outline's area inside [rect]: Sutherland-Hodgman, side by side. */
    private fun List<Offset>.areaIn(rect: Rect): Double {
        fun List<Offset>.cut(depth: (Offset) -> Float): List<Offset> = flatMapIndexed { i, b ->
            val a = this[(i + size - 1) % size]
            val (da, db) = depth(a) to depth(b)
            val crossing = if ((da >= 0) != (db >= 0)) listOf(a + (b - a) * (da / (da - db))) else emptyList()
            if (db >= 0) crossing + b else crossing
        }
        return cut { it.x - rect.left }.cut { rect.right - it.x }.cut { it.y - rect.top }.cut { rect.bottom - it.y }.area()
    }

    private val turns = (0 until 360 step 7).map { it.toFloat() }

    @Test
    fun `no card hides only a scrap of a shape`() = layouts().forEach { (screen, layout) ->
        val bounds = Rect(Offset.Zero, layout.screen)
        turns.forEach { turn ->
            outlines(layout, turn).forEachIndexed { index, outline ->
                val visible = outline.areaIn(bounds)
                layout.cards.forEach { card ->
                    val share = outline.areaIn(card.intersect(bounds)).takeIf { card.overlaps(bounds) }?.div(visible) ?: 0.0
                    assertTrue("$screen shape $index turned $turn: $share behind $card", share == 0.0 || share >= 0.4)
                }
            }
        }
    }

    @Test
    fun `no shape covers the wordmark`() = layouts().forEach { (screen, layout) ->
        turns.forEach { turn ->
            outlines(layout, turn).forEachIndexed { index, outline ->
                assertEquals("$screen shape $index turned $turn", 0.0, outline.areaIn(layout.header), 0.0)
            }
        }
    }

    @Test
    fun `two shapes, 60 to 90 percent of the width, showing at an edge`() = layouts().forEach { (screen, layout) ->
        val placed = placeHomeShapes(layout)
        assertEquals("$screen", 2, placed.size)
        placed.forEach { assertTrue("$screen ${it.size}", it.size / layout.screen.width in 0.599f..0.901f) }
        outlines(layout, 0f).forEach {
            val shown = it.areaIn(Rect(Offset.Zero, layout.screen)) / it.area()
            assertTrue("$screen shows $shown", shown in 0.15..0.7)
        }
    }

    @Test
    fun `on phones 30 to 50 percent of each shape is off-screen`() = phones.forEach { screen ->
        val layout = homeLayout(screen)
        turns.forEach { turn ->
            outlines(layout, turn).forEachIndexed { index, outline ->
                val hidden = 1 - outline.areaIn(Rect(Offset.Zero, layout.screen)) / outline.area()
                assertTrue("$screen shape $index turned $turn hides $hidden", hidden in 0.3..0.51)
            }
        }
    }

    @Test
    fun `no tip shows over the pill`() = layouts().forEach { (screen, layout) ->
        placeHomeShapes(layout).filter { it.center.y > layout.screen.height / 2 }.forEach {
            val pill = layout.pill
            val overPill = sqrt(max(0f, it.size * it.size / 4 - (it.center.y - pill.top) * (it.center.y - pill.top)))
            assertTrue("$screen $it", it.center.x + overPill <= pill.left + pill.height / 2 + 0.1f)
        }
    }

    @Test
    fun `phones get one shape at the top and one at the bottom`() = (phones + Screen(370f, 802f, 34f)).forEach { screen ->
        val (first, second) = placeHomeShapes(homeLayout(screen))
        assertTrue("$screen", first.center.y < screen.height / 2 && second.center.y > screen.height / 2)
    }

    @Test
    fun `a settings list leaves room for the top right shape only`() {
        val title = Rect(57f, 50f, 138f, 80f)
        val layout = HomeLayout(Size(370f, 802f), title, listOf(Rect(16f, 133f, 354f, 802f)), pill = Rect.Zero)
        val shape = placeHomeShapes(layout).single()
        assertTrue("$shape", shape.center.x > 185f && shape.center.y + shape.size / 2 < 133f)
    }

    @Test
    fun `shapes keep apart`() = layouts().forEach { (screen, layout) ->
        val (a, b) = placeHomeShapes(layout)
        assertTrue("$screen", (a.center - b.center).getDistance() > (a.size + b.size) / 2)
    }

    @Test
    fun `nothing is placed before the screen is measured`() {
        assertTrue(placeHomeShapes(HomeLayout(Size.Zero, Rect.Zero, emptyList(), Rect.Zero)).isEmpty())
        assertTrue(placeHomeShapes(HomeLayout(Size(370f, 802f), Rect.Zero, emptyList(), Rect.Zero)).isEmpty())
    }

    private companion object {
        const val TOP_BAR = 64f
        const val QUESTION = 32f
        const val PILL = 42f
        const val BOTTOM_PADDING = 12f
    }
}
