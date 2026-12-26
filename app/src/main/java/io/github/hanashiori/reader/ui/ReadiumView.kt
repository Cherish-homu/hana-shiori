@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package io.github.hanashiori.reader.ui

import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.FragmentActivity
import io.github.hanashiori.reader.data.*
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.preferences.*
import org.readium.r2.shared.publication.Publication

internal class ReadiumControls(private val publication: Publication) {
    var navigator: EpubNavigatorFragment? = null
    private val order = publication.readingOrder
    fun locator(spine: Int, fraction: Float, anchor: String? = null) =
        publication.locatorFromLink(order[spine.coerceIn(order.indices)])?.copyWithLocations(
            progression = if (anchor.isNullOrBlank()) fraction.coerceIn(0f, 1f).toDouble() else null,
            fragments = listOfNotNull(anchor?.takeIf { it.isNotBlank() })
        )
    fun jump(spine: Int, fraction: Float, anchor: String? = null) {
        locator(spine, fraction, anchor)?.let { navigator?.go(it, animated = false) }
    }
    fun percent(value: Float) {
        val scaled = value.coerceIn(0f, 1f) * order.size
        val spine = scaled.toInt().coerceIn(order.indices)
        jump(spine, scaled - spine)
    }
}

private val packagedFonts = mapOf(
    ReaderFont.NOTO_SANS to "noto_sans_sc.ttf",
    ReaderFont.LXGW_WENKAI to "lxgw_wenkai_lite.ttf",
    ReaderFont.OPEN_HUNINN to "open_huninn.ttf",
    ReaderFont.SMILEY_SANS to "smiley_sans.ttf",
    ReaderFont.ZCOOL_XIAOWEI to "zcool_xiaowei.ttf",
    ReaderFont.MA_SHAN_ZHENG to "ma_shan_zheng.ttf",
    ReaderFont.ZHUQUE_FANGSONG to "zhuque_fangsong.ttf",
)

private fun ReaderFont.readiumFamily() = when (this) {
    ReaderFont.SERIF -> FontFamily.SERIF
    ReaderFont.SYSTEM_SANS -> FontFamily.SANS_SERIF
    ReaderFont.SANS_CONDENSED -> FontFamily("sans-serif-condensed")
    ReaderFont.CASUAL -> FontFamily.CURSIVE
    ReaderFont.MONOSPACE -> FontFamily.MONOSPACE
    else -> FontFamily("Hana" + name)
}

@Composable
internal fun ReadiumView(
    activity: FragmentActivity, doc: LoadedDocument.Text, settings: ReaderSettings,
    position: ReadingPosition, controls: ReadiumControls, handle: TextReaderHandle,
    onTap: (Float) -> Unit, onPosition: (ReadingPosition) -> Unit,
) {
    val publication = requireNotNull(doc.publication)
    val manager = activity.supportFragmentManager
    val container = remember(publication) { FrameLayout(activity).apply { id = View.generateViewId() } }
    val tap by rememberUpdatedState(onTap)
    val update by rememberUpdatedState(onPosition)
    val preferences = remember(settings) {
        val (bg, fg) = readerColors(settings.theme)
        EpubPreferences(
            scroll = settings.mode == ReadingMode.VERTICAL,
            fontSize = settings.fontSize / 16.0, lineHeight = settings.lineHeight.toDouble(),
            backgroundColor = Color(bg), textColor = Color(fg), columnCount = ColumnCount.ONE,
            publisherStyles = false,
            fontFamily = settings.font.readiumFamily(),
        )
    }
    val nav = remember(publication) {
        val factory = EpubNavigatorFactory(publication).createFragmentFactory(
            initialLocator = controls.locator(position.spine, position.spineFraction.coerceAtLeast(0f)),
            initialPreferences = preferences,
            configuration = EpubNavigatorFragment.Configuration(
                servedAssets = listOf("fonts/.*"), shouldApplyInsetsPadding = false
            ).apply {
                for ((font, name) in packagedFonts) {
                    addFontFamilyDeclaration(font.readiumFamily()) {
                        addFontFace { addSource("fonts/$name") }
                    }
                }
            },
        )
        factory.instantiate(activity.classLoader, EpubNavigatorFragment::class.java.name) as EpubNavigatorFragment
    }
    AndroidView(factory = { container }, modifier = Modifier.fillMaxSize())
    DisposableEffect(nav) {
        controls.navigator = nav
        val listener = object : InputListener {
            override fun onTap(event: TapEvent): Boolean {
                tap(event.point.x / container.width.coerceAtLeast(1))
                return true
            }
        }
        nav.addInputListener(listener)
        manager.beginTransaction().add(container, nav, "hana-readium").commitNowAllowingStateLoss()
        handle.setPageTurner { if (it > 0) nav.goForward(false) else nav.goBackward(false) }
        onDispose {
            controls.navigator = null
            handle.setPageTurner(null)
            nav.removeInputListener(listener)
            if (!manager.isDestroyed) manager.beginTransaction().remove(nav).commitNowAllowingStateLoss()
        }
    }
    LaunchedEffect(nav, preferences) { nav.submitPreferences(preferences) }
    LaunchedEffect(nav) {
        val order = publication.readingOrder
        val labels = doc.toc.groupBy { it.spine }
        val indices = order.mapIndexed { i, link -> link.url().removeFragment() to i }.toMap()
        nav.currentLocator.collect { locator ->
            indices[locator.href.removeFragment()]?.let { i ->
                val fraction = locator.locations.progression?.toFloat()?.coerceIn(0f, 1f) ?: 0f
                val label = labels[i]?.firstOrNull()?.label ?: locator.title ?: "第 ${i + 1} 章"
                update(ReadingPosition((i + fraction) / order.size, i, i, label, fraction))
            }
        }
    }
}
