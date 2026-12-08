package com.skeler.scanely.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SentValuesTest {
    @Test fun `a late echo of an earlier keystroke is not written back over a later one`() {
        val sent = SentValues()
        sent.add("a")
        sent.add("ab")
        assertTrue("the echo of 'a' must not reset the field to 'a'", sent.isEcho("a"))
        assertTrue(sent.isEcho("ab"))
    }

    @Test fun `a value the app sets itself still reaches the field`() {
        val sent = SentValues()
        sent.add("sk-typed")
        assertFalse("a cleared key is the app's, not an echo", sent.isEcho(""))
        assertTrue(sent.isEcho("sk-typed"))
        assertFalse("an echo is consumed once", sent.isEcho("sk-typed"))
    }
}
