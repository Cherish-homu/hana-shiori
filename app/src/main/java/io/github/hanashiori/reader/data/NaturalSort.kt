package io.github.hanashiori.reader.data

import java.text.Collator
import java.util.Locale

private data class Part(val text: String, val number: Long?, val decimal: Double?)

private fun parts(value: String): List<Part> {
    val out = mutableListOf<Part>()
    var i = 0
    while (i < value.length) {
        val ch = value[i]
        if (ch.isDigit()) {
            val start = i
            while (i < value.length && (value[i].isDigit() || value[i] == '.')) i++
            val token = value.substring(start, i)
            val decimal = token.toDoubleOrNull()
            out += Part("", token.toLongOrNull(), decimal)
        } else {
            val start = i
            while (i < value.length && !value[i].isDigit()) i++
            out += Part(value.substring(start, i).lowercase(Locale.ROOT), null, null)
        }
    }
    return out
}

fun naturalCompare(a: String, b: String): Int {
    val pa = parts(a)
    val pb = parts(b)
    val collator = Collator.getInstance(Locale.CHINA)
    var i = 0
    while (i < pa.size && i < pb.size) {
        val x = pa[i]
        val y = pb[i]
        val compared = when {
            x.number != null && y.number != null -> {
                val dx = x.decimal ?: 0.0
                val dy = y.decimal ?: 0.0
                dx.compareTo(dy)
            }
            else -> collator.compare(x.text, y.text)
        }
        if (compared != 0) return compared
        i++
    }
    return (pa.size - pb.size).let { if (it != 0) it else collator.compare(a, b) }
}

data class VolumeInfo(val seriesKey: String, val volume: Double?, val marker: String?)

private val VOLUME = Regex(
    """(?i)(?:第\s*([0-9]+(?:\.[0-9]+)?)\s*[卷册话回集]|vol(?:ume)?\.?\s*([0-9]+(?:\.[0-9]+)?)|(?:^|[\s_\-（(])([0-9]+(?:\.[0-9]+)?)\s*[卷])""",
)

fun volumeInfo(name: String): VolumeInfo {
    val withoutExtension = name.substringBeforeLast('.')
    val match = VOLUME.find(withoutExtension)
    val value = match?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }?.toDoubleOrNull()
    val marker = match?.value?.trim()
    val base = if (match != null) {
        (withoutExtension.removeRange(match.range))
            .trim(' ', '-', '_', '·', '（', '(', '）', ')', '[', ']')
            .ifBlank { withoutExtension }
    } else withoutExtension
    return VolumeInfo(base, value, marker)
}

fun naturalBookOrder(a: Book, b: Book): Int {
    val va = a.volumeIndex
    val vb = b.volumeIndex
    if (va != null && vb != null && va != vb) return va.compareTo(vb)
    return naturalCompare(a.volumeLabel ?: a.title, b.volumeLabel ?: b.title)
}
