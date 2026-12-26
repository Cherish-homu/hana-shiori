@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package io.github.hanashiori.reader.data

import android.content.Context
import android.net.Uri
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.epub.EpubLayout
import org.readium.r2.shared.publication.epub.layout
import org.readium.r2.shared.publication.presentation.presentation
import org.readium.r2.shared.util.resource.TransformingContainer
import org.readium.r2.shared.util.resource.TransformingResource
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.isRestricted
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.*
import org.readium.r2.shared.util.toAbsoluteUrl
import org.readium.r2.shared.util.toUrl
import org.readium.r2.streamer.PublicationOpener

// Keep the publisher's original document, encoding and relative links. Only
// inject into reflowable UTF-8 HTML, never fixed layouts or binary resources.
private fun Publication.Builder.protectIllustrations() {
    val reflow = manifest.readingOrder.filter {
        (it.properties.layout ?: manifest.metadata.presentation.layout) != EpubLayout.FIXED &&
            it.mediaType?.toString()?.substringBefore(';') in setOf("text/html", "application/xhtml+xml")
    }.map { it.url().removeFragment() }.toSet()
    val end = Regex("</body\\s*>", RegexOption.IGNORE_CASE)
    val injection = "<script type='text/javascript'>//<![CDATA[\n" + ILLUSTRATION_FLOW + "\n//]]></script>"
    container = TransformingContainer(container) { url, resource ->
        if (url !in reflow) resource else TransformingResource(resource) { bytes ->
            if (bytes.size > 4 * 1024 * 1024) return@TransformingResource Try.success(bytes)
            val html = bytes.decodeToString()
            val match = end.find(html)
            if (match == null || '\uFFFD' in html || !html.contains("<img", ignoreCase = true)) Try.success(bytes)
            else Try.success((html.substring(0, match.range.first) + injection + html.substring(match.range.first)).encodeToByteArray())
        }
    }
}

// Readium reads directly from the local archive. Never fall back to HTTP.
internal data class ReadiumBook(val publication: Publication, val toc: List<TocTarget>, val rightToLeft: Boolean)

internal suspend fun loadReadiumBook(context: Context, book: Book, file: File): ReadiumBook {
    var opened: Publication? = null
    try {
        return withContext(Dispatchers.IO) {
            val localOnly = object : HttpClient {
                override suspend fun stream(request: HttpRequest): HttpTry<HttpStreamResponse> =
                    Try.failure(HttpError.MalformedResponse(null))
            }
            val url = book.sourceUri?.let { Uri.parse(it).toAbsoluteUrl() } ?: file.toUrl()
            val asset = AssetRetriever(context.contentResolver, localOnly).retrieve(url).getOrNull()
                ?: error("Readium 无法读取本地文件，请切回花栞排版")
            val publication = try {
                PublicationOpener(org.readium.r2.streamer.parser.epub.EpubParser())
                    .open(asset, allowUserInteraction = false, onCreatePublication = { protectIllustrations() }).getOrNull()
                    ?: error("Readium 无法解析此书，请切回花栞排版")
            } catch (e: Exception) {
                asset.close()
                throw e
            }
            opened = publication
            check(!publication.isRestricted) { "本书受保护，无法打开" }
            val order = publication.readingOrder
            check(order.isNotEmpty()) { "未找到阅读顺序" }
            val index = order.mapIndexed { i, link -> link.url().removeFragment() to i }.toMap()
            val toc = mutableListOf<TocTarget>()
            fun collect(links: List<Link>) {
                for (link in links) {
                    val href = link.url()
                    index[href.removeFragment()]?.let { i ->
                        toc += TocTarget(link.title ?: "第 ${i + 1} 章", i, href.fragment)
                    }
                    collect(link.children)
                }
            }
            collect(publication.tableOfContents)
            ReadiumBook(publication, toc.ifEmpty {
                order.mapIndexed { i, link -> TocTarget(link.title ?: "第 ${i + 1} 章", i) }
            }, rightToLeft = publication.metadata.readingProgression?.name == "RTL")
        }
    } catch (e: Exception) {
        opened?.close()
        throw e
    }
}
