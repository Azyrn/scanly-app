package com.skeler.scanely.core.pdftools.html2pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunningStringsTest {
    private val css = """
        /* comment { with braces } */
        @page { size: A4; margin: 2cm;
          @top-left { content: "Report"; font: 9pt sans-serif }
          @top-right { content: string(chapter); }
          @bottom-center { content: "Page " counter(page) " of " counter(pages) } }
        @page :left { @top-left { content: string(section, last) } }
        @page cover { @top-right { content: none } }
        @media screen { h3 { string-set: nope content() } }
        @media print { h1 { string-set: chapter "Ch. " content(), title attr(data-t); break-before: page } }
        h2 { string-set: section content(text) }
        p { content: "a;b" }
    """.trimIndent()

    @Test
    fun parsesSetsAndStringBoxes() {
        val sheet = RunningStrings.parse(css)
        assertTrue(sheet.needed)
        assertEquals(listOf("h1", "h2"), sheet.sets.map { it.selector })
        assertEquals(listOf("chapter", "title"), sheet.sets[0].sets.map { it.first })
        assertEquals(listOf('s' to "Ch. ", 't' to ""), sheet.sets[0].sets[0].second)
        assertEquals(listOf('a' to "data-t"), sheet.sets[0].sets[1].second)
        val boxes = sheet.boxes.map { "${it.pageSelector}|${it.box}|${it.content}" }
        assertTrue("|top-right|string(chapter)" in boxes)
        assertTrue(":left|top-left|string(section, last)" in boxes)
        assertTrue("cover|top-right|none" in boxes)
    }

    @Test
    fun resolvesPoliciesPerPage() {
        val a = listOf(
            RunningStrings.Assignment("chapter", "One", 0.1, "One"),
            RunningStrings.Assignment("chapter", "Two", 0.5, "Two"),
            RunningStrings.Assignment("chapter", "Three", 0.6, "Three")
        )
        val pages = listOf(1, 3, 3)
        fun r(policy: String, page: Int) = RunningStrings.resolve("chapter", policy, a, pages, page)
        assertEquals("", r("first", 0))
        assertEquals("One", r("first", 1))
        assertEquals("One", r("first", 2))
        assertEquals("Two", r("first", 3))
        assertEquals("Three", r("last", 3))
        assertEquals("One", r("start", 3))
        assertEquals("", r("first-except", 3))
        assertEquals("One", r("first-except", 2))
    }

    @Test
    fun overlayDrawsOnlyStringBoxesOnMatchingPages() {
        val sheet = RunningStrings.parse(css)
        val a = listOf(
            RunningStrings.Assignment("chapter", "Ch. \"A\"", 0.2, "A"),
            RunningStrings.Assignment("section", "S1", 0.3, "S1")
        )
        val out = OverlayPages.css(sheet, a, listOf(0, 1), 2)
        val p0 = out.substringAfter("@page scanly-s0{").substringBefore("\n")
        val p1 = out.substringAfter("@page scanly-s1{").substringBefore("\n")
        assertTrue(p0.contains("@top-right{content:\"Ch. \\\"A\\\"\"}"))
        assertTrue(p0.contains("@top-left{content:none}"))
        assertTrue(p0.contains("@bottom-center{content:none}"))
        assertTrue(p1.contains("@top-left{content:\"S1\"}"))
        assertTrue(OverlayPages.pageMatches(":left", 1))
        assertFalse(OverlayPages.pageMatches("cover", 0))
    }

    @Test
    fun assignmentsFallBackToTheirPlaceInTheDocument() {
        val a = listOf(
            RunningStrings.Assignment("c", "x", 0.1, "Alpha"),
            RunningStrings.Assignment("c", "y", 0.9, "not printed")
        )
        assertEquals(listOf(0, 3), RunningStrings.pagesOf(a, listOf("alpha", "", "", "")))
    }

    @Test
    fun readsThePageSize() {
        fun size(v: String) = CssPageSize.parse(v)?.let { (w, h) -> Math.round(w) to Math.round(h) }
        assertEquals(420L to 595L, size("A5"))
        assertEquals(595L to 420L, size("A5 landscape"))
        assertEquals(612L to 792L, size("letter portrait"))
        assertEquals(288L to 432L, size("4in 6in"))
        assertEquals(283L to 283L, size("10cm"))
        assertEquals(null, size("auto"))
        assertEquals(null, size("1mm 1mm"))
        assertEquals(420L to 595L, RunningStrings.parse(css.replace("size: A4", "size: A5")).pageSize?.let { (w, h) -> Math.round(w) to Math.round(h) })
    }

    @Test
    fun readsFootnoteRulesAndPageMargins() {
        val sheet = RunningStrings.parse(
            "@page { size: A4; margin: 25mm 20mm; margin-bottom: 1in; @top-left { margin: 9pt; content: \"x\" } }\n" +
                ".fn { float: footnote; font-size: 8pt } aside.note { float: left }"
        )
        assertEquals(listOf(".fn"), sheet.footnotes)
        val m = sheet.margins!!
        assertEquals(70.87, m.top!!.resolve(595.0, 842.0), 0.01)
        assertEquals(56.69, m.left!!.resolve(595.0, 842.0), 0.01)
        assertEquals(72.0, m.bottom!!.resolve(595.0, 842.0), 0.01)
        val (w, h) = FootnoteLayout.pageBoxPx(PageGeometry(595, 842, 28), m)
        assertEquals((595 - 2 * 56.69) * 4 / 3, w, 0.1)
        assertEquals((842 - 70.87 - 72) * 4 / 3, h, 0.1)
        assertEquals(PageGeometry(595, 842, 28).contentWidthPx, FootnoteLayout.pageBoxPx(PageGeometry(595, 842, 28), null).first, 0.01)
    }

    @Test
    fun footnoteChecksCountNotesOnTheirCallsPage() {
        val layout = FootnoteLayout(
            2,
            2,
            listOf(
                FootnoteLayout.Check("dolor sit amet.1", "1. First note"),
                FootnoteLayout.Check("magna aliqua.2", "2. Second note")
            )
        )
        val pages = listOf("lorem dolor sit amet.1 more\n1. First note", "magna aliqua.2\nnothing", "2. Second note")
        assertEquals(1, layout.verified(pages))
    }

    @Test
    fun readsCrossReferenceRulesAndFindsTargetPages() {
        val sheet = RunningStrings.parse(
            "a.toc::after, .x:before { content: \" page \" target-counter(attr(href url), page) }\n" +
                "a::after { content: \" (link)\" }"
        )
        assertEquals(listOf("a.toc" to false, ".x" to true), sheet.crossRefs.map { it.selector to it.before })
        assertEquals(listOf(CrossRefs.Part('s', " page "), CrossRefs.Part('n', "href")), sheet.crossRefs[0].parts)
        val layout = CrossRefs.Layout(
            2,
            listOf(CrossRefs.Target("a", "qzxref0qzxref", 0.0), CrossRefs.Target("b", "qzxref1qzxref", 0.0),
                CrossRefs.Target("c", "qzxref2qzxref", 0.0))
        )
        val pages = listOf("Contents Alpha page 00 Beta page 00", "qzxref0qzxref Alpha text", "more", "qzx ref1qzxref Beta")
        assertEquals(mapOf("a" to 2, "b" to 4), CrossRefs.pages(layout, pages))
    }

    @Test
    fun readsLeadersTargetTextAndFootnoteStyling() {
        val sheet = RunningStrings.parse(
            "a.toc::after { content: leader(dotted) target-counter(attr(href), page) }\n" +
                "a.see::after { content: \" (\" target-text(attr(href)) \")\" }\n" +
                ".fn::footnote-call { content: \"[\" counter(footnote) \"]\"; color: #a00 }\n" +
                ".fn::footnote-marker { font-weight: bold }\n" +
                "@page { margin: 2cm; @footnote { border-top: 1pt solid #444 } }"
        )
        assertEquals(
            listOf(CrossRefs.Part('l', ". "), CrossRefs.Part('n', "href")),
            sheet.crossRefs[0].parts
        )
        assertEquals(
            listOf(CrossRefs.Part('s', " ("), CrossRefs.Part('t', "href"), CrossRefs.Part('s', ")")),
            sheet.crossRefs[1].parts
        )
        val st = sheet.footnoteStyle
        assertEquals("\"[\" counter(scanly-fn) \"]\"", st.callContent)
        assertTrue(st.callCss.contains("color: #a00") && !st.callCss.contains("content"))
        assertEquals(null, st.markerContent)
        assertTrue(st.markerCss.contains("font-weight: bold"))
        assertTrue(st.areaCss.contains("border-top: 1pt solid #444"))
    }

    @Test
    fun crossReferencesFollowATargetPushedOnByWiderNumbers() {
        val layout = CrossRefs.Layout(1, listOf(CrossRefs.Target("a", "m0", 0.0, "Results"), CrossRefs.Target("b", "m1", 0.0, "Gone")))
        val pages = listOf("Contents Results 9", "text", "Results body")
        assertEquals(mapOf("a" to 3, "b" to 2), CrossRefs.pagesByText(layout, pages, mapOf("a" to 2, "b" to 2)))
    }

    @Test
    fun readsPrinceSpellings() {
        val sheet = RunningStrings.parse(
            "h2 { string-set: title contents } .sn { float: footnote page } " +
                ".sn::footnote-call { content: \"[\" counter(sn) \"] \" } @page { @top-right { content: string(title) } }"
        )
        assertEquals(listOf('t' to ""), sheet.sets[0].sets[0].second)
        assertEquals(listOf(".sn"), sheet.footnotes)
        assertEquals("\"[\" counter(sn) \"] \"", sheet.footnoteStyle.callContent)
    }

    @Test
    fun footnoteCountersOfTheNoteBecomeItsNumberOthersStay() {
        val sheet = RunningStrings.parse(
            ".sn { float: footnote; counter-increment: sn } .x { float: footnote bogus } h1 { string-set: t counter(contents) }" +
                ".sn::footnote-call { content: counter(chapter) \".\" counter(sn) }"
        )
        assertEquals(listOf(".sn"), sheet.footnotes)
        assertEquals("counter(chapter) \".\" counter(scanly-fn)", sheet.footnoteStyle.callContent)
        val styles = StringBuilder()
        assertEquals(
            "counter(scanly-fn, scanly-sym-1)",
            FootnoteStyle.symbolsToStyles(FootnoteStyle.css("counter(footnote, symbols('*', '†'))", emptySet()), styles)
        )
        assertEquals("@counter-style scanly-sym-1{system:symbolic;symbols:'*' '†'}", styles.toString())
        assertTrue(sheet.sets.isEmpty())
    }

    @Test
    fun pageNumberedFootnotes() {
        val sheet = RunningStrings.parse(
            "@page { counter-reset: footnote } span { float: footnote } " +
                "::footnote-call { content: \"[\" counter(page) \".\" counter(footnote) \"]\" }"
        )
        assertTrue(sheet.footnoteStyle.perPage)
        assertEquals("\"[\" counter(scanly-page) \".\" counter(scanly-fn) \"]\"", sheet.footnoteStyle.callContent)
    }

    @Test
    fun footnoteCheckUsesTheTextAfterACallWhenTheTextBeforeRepeats() {
        val layout = FootnoteLayout(
            2,
            2,
            listOf(
                FootnoteLayout.Check("magna aliqua.", "Note one", "Paragraph 2"),
                FootnoteLayout.Check("magna aliqua.", "Note two", "Paragraph 9")
            )
        )
        val pages = listOf("magna aliqua. Paragraph 2 Note one", "magna aliqua. Paragraph 9 Note two")
        assertEquals(2, layout.verified(pages))
    }

    @Test
    fun aRunningElementAtTheEndBelongsToTheLastPage() {
        val text = "Lorem ipsum dolor sit amet, cillum dolore eu fugiat nulla pariatur."
        val pages = List(4) { "$text $text" }
        val els = listOf(
            RunningElements.Element("header", "<div>A</div>", 0.0, "Lorem ipsum dolor sit amet", ""),
            RunningElements.Element("header", "<div>B</div>", 0.98, "", "dolore eu fugiat nulla pariatur.")
        )
        assertEquals(listOf(0, 3), RunningElements.pagesOf(els, pages))
    }

    @Test
    fun pageMarginsInViewportUnitsFollowThePage() {
        val m = RunningStrings.parse("@page { size: A4; margin: 10vw }").margins!!
        assertEquals(59.5, m.left!!.resolve(595.0, 842.0), 0.01)
        assertEquals(59.5, m.top!!.resolve(595.0, 842.0), 0.01)
        val (w, h) = FootnoteLayout.pageBoxPx(PageGeometry(595, 842, 28), m)
        assertEquals((595 - 119.0) * 4 / 3, w, 0.1)
        assertEquals((842 - 119.0) * 4 / 3, h, 0.1)
    }
}
