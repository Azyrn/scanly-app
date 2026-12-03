package com.skeler.scanely.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.skeler.scanely.ui.theme.SeedPalettes
import com.skeler.scanely.ui.theme.seedColorScheme
import com.skeler.scanely.ui.theme.toOledBlack
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeShapeTintTest {

    private val schemes: Map<String, ColorScheme> = SeedPalettes.ALL.flatMap { seed ->
        val dark = seedColorScheme(seed, dark = true)
        listOf(
            "${seed.name} light" to seedColorScheme(seed, dark = false),
            "${seed.name} dark" to dark,
            "${seed.name} black" to dark.toOledBlack()
        )
    }.toMap()

    private fun contrast(a: Color, b: Color): Float {
        val (high, low) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (high + 0.05f) / (low + 0.05f)
    }

    @Test
    fun `visible but quiet in every palette and theme`() = schemes.forEach { (name, scheme) ->
        val tint = homeShapeTint(scheme)
        val shape = tint.compositeOver(scheme.background)
        val step = "$name alpha ${tint.alpha} contrast ${contrast(shape, scheme.background)} step ${oklabStep(shape, scheme.background)}"
        assertTrue(step, contrast(shape, scheme.background) in 1.0f..1.085f)
        assertTrue(step, oklabStep(shape, scheme.background) >= 0.02f)
        assertTrue(step, contrast(scheme.onBackground, shape) >= 7f)
    }

    @Test
    fun `the pill stands off the shape and its label stays readable`() = schemes.forEach { (name, scheme) ->
        val pill = homePillColor(scheme)
        assertTrue(name, oklabStep(pill, homeShapeTint(scheme).compositeOver(scheme.background)) >= 0.02f)
        assertTrue(name, contrast(scheme.onSurface, pill) >= 7f)
    }
}
