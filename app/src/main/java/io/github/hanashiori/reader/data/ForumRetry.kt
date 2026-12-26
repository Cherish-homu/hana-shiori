package io.github.hanashiori.reader.data

import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

internal class TemporaryForumError(val retryAfter: Long? = null) : IOException("论坛暂时不可用")

/** Only retry idempotent reads, before parsing, writing a checkpoint or appending a ZIP entry. */
internal suspend fun <T> retryForumRead(
    label: String,
    progress: (String) -> Unit,
    pause: suspend (Long) -> Unit = { delay(it) },
    read: suspend () -> T,
): T {
    var retries = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        try {
            return read()
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            if (e !is SocketTimeoutException && e !is SocketException && e !is UnknownHostException &&
                e !is EOFException && e !is TemporaryForumError) throw e
            val minimum = (e as? TemporaryForumError)?.retryAfter ?: 0L
            if (retries == 3 || minimum > 120) {
                throw IOException("$label 网络暂时不可用，稍后可从断点继续", e)
            }
            val seconds = maxOf(minimum, 2L shl retries)
            retries++
            progress("$label · 网络中断，${seconds} 秒后自动重试（$retries/3）")
            pause(seconds * 1000)
            currentCoroutineContext().ensureActive()
            progress("$label · 正在重试（$retries/3）")
        }
    }
}
