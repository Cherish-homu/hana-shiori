package io.github.hanashiori.reader.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

data class TxtSource(
    val htmlFile: File,
    val toc: List<TocTarget>,
    val encoding: String,
    val characters: Int,
)

/** Local plain text; chapter templates reuse the EPUB navigation/reading engine. */
object TxtParser {
    private const val MAX_BYTES = 32 * 1024 * 1024
    private const val SECTION_CHARACTERS = 12000
    private val heading = Regex(
        "^(?:第[0-9０-９一二三四五六七八九十百千万零〇两]+[章节節回卷部篇集话話](?:[\\s　:：、.．-].*)?|" +
            "(?:序章|序言|前言|楔子|引子|终章|終章|尾声|尾聲|后记|後記|番外)(?:[\\s　:：、.．-].*)?|" +
            "chapter\\s+[0-9ivxlcdm]+(?:[\\s:.-].*)?)$",
        RegexOption.IGNORE_CASE,
    )

    private data class Decoded(val text: String, val encoding: String)

    fun inspect(file: File) {
        file.inputStream().use { read(it) }
    }

    fun open(input: InputStream, contentDir: File): TxtSource {
        val decoded = input.use { read(it) }
        contentDir.mkdirs()
        val templates = StringBuilder()
        val toc = mutableListOf<TocTarget>()
        val body = StringBuilder()
        var baseLabel = "正文"
        var part = 1
        var sectionCharacters = 0

        fun flush() {
            if (body.isEmpty()) return
            val index = toc.size
            val label = if (part == 1) baseLabel else "$baseLabel（续 $part）"
            val escapedLabel = escape(label)
            templates.append("<template class=\"hana-chapter-template\" data-spine=\"").append(index)
                .append("\" data-title=\"").append(escapedLabel).append("\"><section class=\"chapter\" id=\"ch")
                .append(index).append("\" data-spine=\"").append(index).append("\" data-title=\"")
                .append(escapedLabel).append("\">").append(body).append("</section></template>")
            toc += TocTarget(label, index)
            body.setLength(0)
            sectionCharacters = 0
        }

        decoded.text.lineSequence().forEach { raw ->
            checkInterrupted()
            val trimmed = raw.trim()
            if (trimmed.length in 1..80 && heading.matches(trimmed)) {
                flush()
                baseLabel = trimmed
                part = 1
                body.append("<h2>").append(escape(trimmed)).append("</h2>")
                sectionCharacters = trimmed.length
            } else {
                // Bound even a book exported as one enormous line; keep every
                // character in order without one giant active DOM chapter.
                val pieces = if (raw.isEmpty()) sequenceOf("") else paragraphChunks(raw)
                pieces.forEach { line ->
                    if (sectionCharacters + line.length > SECTION_CHARACTERS && body.isNotEmpty()) {
                        flush()
                        part++
                    }
                    body.append("<p class=\"txt-line\">")
                        .append(if (line.isBlank()) "&#160;" else escape(line))
                        .append("</p>")
                    sectionCharacters += line.length.coerceAtLeast(1)
                }
            }
        }
        flush()
        val html = File(contentDir, "hana-reader.html")
        html.writeText(DocxParser.readerHtml("", templates.toString()), Charsets.UTF_8)
        return TxtSource(html, toc, decoded.encoding, decoded.text.length)
    }

    private fun read(input: InputStream): Decoded {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16384)
        while (true) {
            checkInterrupted()
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > MAX_BYTES) throw BookImportException("TXT 超过 32 MiB，暂时无法打开")
            output.write(buffer, 0, count)
        }
        val bytes = output.toByteArray()
        fun prefix(vararg values: Int) = bytes.size >= values.size && values.indices.all { (bytes[it].toInt() and 255) == values[it] }
        fun decode(name: String, skip: Int = 0): String = Charset.forName(name).newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, skip, bytes.size - skip)).toString()
        val (text, encoding) = try {
            when {
                prefix(0xff, 0xfe, 0, 0) || prefix(0, 0, 0xfe, 0xff) -> throw BookImportException("暂不支持 UTF-32 TXT，请另存为 UTF-8")
                prefix(0xef, 0xbb, 0xbf) -> decode("UTF-8", 3) to "UTF-8"
                prefix(0xff, 0xfe) -> decode("UTF-16LE", 2) to "UTF-16LE"
                prefix(0xfe, 0xff) -> decode("UTF-16BE", 2) to "UTF-16BE"
                else -> try {
                    decode("UTF-8") to "UTF-8"
                } catch (_: CharacterCodingException) {
                    decode("GB18030") to "GB18030"
                }
            }
        } catch (_: CharacterCodingException) {
            throw BookImportException("无法识别 TXT 编码，请另存为 UTF-8")
        }
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n').replace('\u000c', '\n').trim('\n', '\ufeff')
        if (normalized.isBlank()) throw BookImportException("TXT 正文为空")
        if ('\u0000' in normalized || normalized.count { it.code < 32 && it != '\n' && it != '\t' } > normalized.length / 20) {
            throw BookImportException("这个文件不是可读取的 TXT 文本")
        }
        return Decoded(normalized, encoding)
    }

    private fun escape(value: String): String = value.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;")

    private fun paragraphChunks(value: String): Sequence<String> = sequence {
        var start = 0
        while (start < value.length) {
            var end = (start + 1600).coerceAtMost(value.length)
            if (end < value.length && Character.isHighSurrogate(value[end - 1]) && Character.isLowSurrogate(value[end])) end--
            yield(value.substring(start, end))
            start = end
        }
    }

    private fun checkInterrupted() {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("TXT 准备已取消")
    }
}
