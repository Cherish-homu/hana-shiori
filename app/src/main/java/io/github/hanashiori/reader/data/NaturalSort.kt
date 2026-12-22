package io.github.hanashiori.reader.data

import java.math.BigDecimal
import java.text.Collator
import java.util.Locale

// Keep one instance per sort so titles are parsed once and released afterward.
internal class NaturalOrder : Comparator<String> {
    private val collator: Collator = Collator.getInstance(Locale.CHINA)
    private val cache: MutableMap<String, List<Part>> = HashMap()

    private fun partsOf(value: String): List<Part> =
        cache.getOrPut(value) { tokenize(value) }

    private fun tokenize(value: String): List<Part> {
        val out = mutableListOf<Part>()
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch.isDigit()) {
                val start = i
                while (i < value.length && value[i].isDigit()) i++
                if (i < value.length && value[i] == '.' &&
                    i + 1 < value.length && value[i + 1].isDigit()
                ) {
                    i++
                    while (i < value.length && value[i].isDigit()) i++
                }
                val token = value.substring(start, i)
                out += Part("", BigDecimal(token))
            } else {
                val start = i
                while (i < value.length && !value[i].isDigit()) i++
                out += Part(value.substring(start, i).lowercase(Locale.ROOT), null)
            }
        }
        return out
    }

    override fun compare(a: String, b: String): Int {
        val pa = partsOf(a)
        val pb = partsOf(b)
        var i = 0
        while (i < pa.size && i < pb.size) {
            val x = pa[i]
            val y = pb[i]
            val compared = when {
                x.number != null && y.number != null -> x.number.compareTo(y.number)
                x.number != null -> -1
                y.number != null -> 1
                else -> collator.compare(x.text, y.text)
            }
            if (compared != 0) return compared
            i++
        }
        if (pa.size != pb.size) return pa.size - pb.size
        return collator.compare(a, b)
    }

    val byBook: Comparator<Book> = Comparator { a, b ->
        val order = compareValuesBy(a, b, nullsLast<Double>()) { it.volumeIndex }
        if (order != 0) order
        else compare(a.volumeLabel ?: a.title, b.volumeLabel ?: b.title)
    }

    private data class Part(val text: String, val number: BigDecimal?)
}

data class VolumeInfo(val seriesKey: String, val volume: Double?, val marker: String?)

private val VOLUME = Regex(
    """(?i)(?:第\s*([0-9]+(?:\.[0-9]+)?)\s*[卷册话回集]|vol(?:ume)?\.?\s*([0-9]+(?:\.[0-9]+)?)|(?:^|[\s_\-（(])([0-9]+(?:\.[0-9]+)?)\s*[卷])""",
)

fun volumeInfo(name: String): VolumeInfo {
    val withoutExtension = if (formatForName(name) != null) name.substringBeforeLast('.') else name
    // Match full-width digits without changing the displayed series or marker.
    val normalized = withoutExtension.map { if (it in '０'..'９') '0' + (it - '０') else it }.joinToString("")
    val match = VOLUME.find(normalized)
    val value = match?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }?.toDoubleOrNull()
    val marker = match?.let { withoutExtension.substring(it.range).trim() }
    val base = if (match != null) {
        (withoutExtension.removeRange(match.range))
            .trim(' ', '-', '_', '·', '（', '(', '）', ')', '[', ']')
            .ifBlank { withoutExtension }
    } else withoutExtension
    return VolumeInfo(base, value, marker)
}
