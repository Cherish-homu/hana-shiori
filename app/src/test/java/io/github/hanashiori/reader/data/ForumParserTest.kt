package io.github.hanashiori.reader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ForumParserTest {
    private val mobilePid123Html = """
        <!doctype html>
        <html>
        <head><title>帖子</title></head>
        <body>
          <span id="thread_subject">示例帖子标题</span>
          <div id="post_4521">
            <div class="authi">
              <a class="xw1" href="home.php?mod=space&amp;uid=12345">Alice</a>
            </div>
            <div id="authorposton4521">
              <span title="2024-03-15 14:22">发表于 2024-03-15 14:22</span>
            </div>
            <div id="postmessage_4521">
              <div>这是第 4514 楼的正文内容。</div>
              <div>pid123 的引用消息。</div>
            </div>
          </div>
          <a id="pid123"></a>
        </body>
        </html>
    """.trimIndent()

    @Test
    fun parseDesktopMessage() {
        val url = "https://bbs.yamibo.com/forum.php?mod=viewthread&tid=8800&pid=123"
        val page = parseThread(mobilePid123Html, url)

        assertEquals("示例帖子标题", page.title)
        assertEquals(1, page.posts.size)

        val post = page.posts.single()
        assertEquals("postmessage_4521", post.id)
        assertEquals("12345", post.uid)
        assertEquals("Alice", post.name)
        assertEquals("2024-03-15 14:22", post.timestamp)

        val text = post.parts.filter { it.text.isNotEmpty() }.joinToString("\n") { it.text }
        assertTrue("expected pid123 reference body", text.contains("pid123 的引用消息"))
        assertFalse(page.next)
    }

    private val lazyImageHtml = """
        <!doctype html>
        <html>
        <body>
          <span id="thread_subject">懒加载图片测试</span>
          <div id="post_7001">
            <div class="authi"><a href="home.php?mod=space&amp;uid=777">Bob</a></div>
            <div id="authorposton7001"><span title="2024-04-01 08:05">2024-04-01 08:05</span></div>
            <div id="postmessage_7001">
              <p>第一段文字。</p>
              <img class="lazy" src="/static/image/common/loading.gif"
                   data-src="https://bbs.yamibo.com/attachment/photo1.jpg" />
              <img id="aimg_99" src="/static/image/common/none.gif"
                   zoomfile="https://bbs.yamibo.com/attachment/photo2.png" />
              <img class="vm" smilieid="12" src="/static/image/smiley/default/smile.gif" />
            </div>
          </div>
        </body>
        </html>
    """.trimIndent()

    @Test
    fun parseLazyLoadedImages() {
        val url = "https://bbs.yamibo.com/thread-9001-1-1.html"
        val page = parseThread(lazyImageHtml, url)
        val post = page.posts.single()

        val images = post.parts.filter { it.image.isNotEmpty() }.map { it.image }
        assertEquals(
            listOf(
                "https://bbs.yamibo.com/attachment/photo1.jpg",
                "https://bbs.yamibo.com/attachment/photo2.png",
            ),
            images,
        )
        assertTrue(images.none { it.contains("/static/image/") })
    }

    private val visibleShowhideHtml = """
        <!doctype html>
        <html>
        <body>
          <span id="thread_subject">隐藏内容可见测试</span>
          <div id="post_8001">
            <div class="authi"><a href="home.php?mod=space&amp;uid=900">Carol</a></div>
            <div id="authorposton8001"><span title="2024-05-02 11:11">2024-05-02 11:11</span></div>
            <div id="postmessage_8001">
              <div>公开的前言部分。</div>
              <div class="showhide">
                <div class="showhide_hidden">不应导入的内容</div>
                <div class="content">这是已解锁的隐藏回复内容。</div>
              </div>
              <div>后续正文。</div>
            </div>
          </div>
        </body>
        </html>
    """.trimIndent()

    @Test
    fun parseVisibleShowhideBlock() {
        val url = "https://bbs.yamibo.com/thread-9002-1-1.html"
        val page = parseThread(visibleShowhideHtml, url)
        val post = page.posts.single()

        val joined = post.parts.filter { it.text.isNotEmpty() }.joinToString("\n") { it.text }
        assertTrue("showhide body should be visible", joined.contains("这是已解锁的隐藏回复内容"))
        assertTrue(joined.contains("公开的前言部分"))
        assertTrue(joined.contains("后续正文"))
        assertFalse(joined.contains("不应导入的内容"))
    }

    private val paginatedHtml = """
        <!doctype html>
        <html>
        <body>
          <span id="thread_subject">分页测试</span>
          <div id="post_9001">
            <div class="authi"><a href="home.php?mod=space&amp;uid=101">Dave</a></div>
            <div id="authorposton9001"><span title="2024-06-01 09:00">2024-06-01 09:00</span></div>
            <div id="postmessage_9001"><div>第一页的某个回复。</div></div>
          </div>
          <div class="pg">
            <label><span title="共 5 页">/ 5 页</span></label>
            <a href="thread-9003-2-1.html">2</a>
            <a class="nxt" href="thread-9003-2-1.html">下一页</a>
          </div>
        </body>
        </html>
    """.trimIndent()

    @Test
    fun parsePagination() {
        val url = "https://bbs.yamibo.com/thread-9003-1-1.html"
        val page = parseThread(paginatedHtml, url)

        assertTrue("expected next=true when there are later pages", page.next)
        assertEquals(5, page.lastPage)
    }

    private val deniedHtml = """
        <!doctype html>
        <html>
        <body>
          <div id="messagetext">
            <p>抱歉，您没有权限访问该版块</p>
          </div>
        </body>
        </html>
    """.trimIndent()

    @Test
    fun parsePermissionDeniedRaisesHelpfulError() {
        val url = "https://bbs.yamibo.com/thread-9999-1-1.html"
        try {
            parseThread(deniedHtml, url)
            fail("expected parseThread to throw on permission-denied page")
        } catch (e: IllegalArgumentException) {
            assertTrue(
                "message should include forum reason, was: ${e.message}",
                e.message.orEmpty().contains("没有权限访问该版块"),
            )
            assertTrue(
                "message should hint at login/permission, was: ${e.message}",
                e.message.orEmpty().contains("阅读权限"),
            )
        }
    }

    @Test fun mobileMessageAndQueryPagination() {
        val html = """<h1 class="thread_tit">手机主题</h1><div id="pid123">
          <div class="pi"><a href="space-uid-99.html">作者</a></div>
          <div class="message">正文<div class="showhide"><h4>提示</h4>可见内容</div>
          <span style="display:none">不可见</span><div class="locked">受限</div>
          <img data-original="/data/attachment/a.jpg" src="/static/image/blank.gif"></div></div>
          <div class="pgbtn"><a href="forum.php?mod=viewthread&amp;tid=42&amp;page=3">下一页</a></div>"""
        val page = parseThread(html, "${FORUM}forum.php?mod=viewthread&tid=42&page=2")
        assertTrue(page.next)
        assertEquals("99", page.posts.single().uid)
        assertEquals(listOf("正文", "可见内容"), page.posts.single().parts.map { it.text }.filter { it.isNotBlank() })
        assertEquals("${FORUM}data/attachment/a.jpg", page.posts.single().parts.last().image)
        assertFalse(parseThread(html, "${FORUM}forum.php?mod=viewthread&tid=42&page=3").next)
    }

    @Test fun legacyEncoding() {
        assertEquals("百合会", decodeForumPage("百合会".toByteArray(charset("GB18030"))))
    }

    @Test fun repeatedAttachmentAndHiddenReplies() {
        val html = """<title>帖子 - 论坛</title>
            <div id="post_11"><div id="postmessage_11">甲<img file="data/attachment/a.jpg"></div>
            <div class="pattl"><img src="data/attachment/a.jpg"></div></div>
            <div id="post_12" hidden><div id="postmessage_12">不可见</div></div>
            <div id="post_13"><div id="postmessage_13">乙<a href="thread-91-1-1.html">续篇</a></div></div>
            <div class="pg"><a class="nxt" href="thread-99-2-1.html">其他帖子</a></div>"""
        val page = parseThread(html, "${FORUM}thread-42-1-1.html")
        assertFalse(page.next)
        assertEquals(2, page.posts.size)
        assertEquals(1, page.posts.first().parts.count { it.image.isNotEmpty() })
        assertTrue(page.posts.last().parts.single().text.contains("thread-91-1-1.html"))
    }
}
