package com.skeler.scanely.core.pdftools.pdf2md

/**
 * Arabic letters by their skeleton (rasm): the shape left without dots and hamza. Letters that differ
 * only by their dots share one, so "ض" and "ص", "ة" and "ه", "ي" and "ٮ" compare alike.
 */
internal object ArabicSkeleton {
    private val classes = mapOf(
        'B' to "بتثنيىئٮںپ",
        'H' to "جحخچ",
        'D' to "دذ",
        'R' to "رزژ",
        'S' to "سش",
        'C' to "صض",
        'T' to "طظ",
        'E' to "عغ",
        'F' to "فقڡٯڤ",
        'O' to "هةۀ",
        'A' to "اأإآٱء",
        'W' to "وؤ",
        'K' to "كکگ"
    )
    private val skeleton: Map<Int, Int> = buildMap {
        for ((key, letters) in classes) letters.forEach { put(it.code, key.code) }
    }

    fun of(code: Int): Int = skeleton[code] ?: code
}
