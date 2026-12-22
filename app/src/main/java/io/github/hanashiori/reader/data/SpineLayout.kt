package io.github.hanashiori.reader.data

// A fixed cover or plate does not make a long prose chapter a single page.
internal fun uniformlyFixed(defaultFixed: Boolean, properties: List<String>): Boolean {
    val whitespace = Regex("""\s+""")
    return properties.isNotEmpty() && properties.all { value ->
        val tokens = value.lowercase().split(whitespace)
        when {
            "rendition:layout-reflowable" in tokens -> false
            "rendition:layout-pre-paginated" in tokens -> true
            else -> defaultFixed
        }
    }
}


// Older builds saved one page per spine for mixed-layout novels. Such a
// position identifies the chapter, but says nothing about progress inside it.
internal fun wasFixedPage(count: Int, page: Int, spine: Int, fraction: Float): Boolean =
    count > 1 && page == spine && page in 0 until count &&
        kotlin.math.abs(fraction - page.toFloat() / (count - 1)) < 0.000001f
