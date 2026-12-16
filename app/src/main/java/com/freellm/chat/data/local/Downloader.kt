package com.freellm.chat.data.local

import com.freellm.chat.data.dictation.ModelStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

enum class FetchResult { OK, NO_SPACE, FAILED, DENIED, BAD_SIZE }

data class LocalProgress(val id: String, val done: Long, val total: Long, val extracting: Boolean = false)

class Downloader(http: OkHttpClient) {
    private val dl = http.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()

    suspend fun fetch(
        url: String,
        part: File,
        approxBytes: Long,
        onProgress: (Long, Long) -> Unit
    ): FetchResult = withContext(Dispatchers.IO) {
        var call: okhttp3.Call? = null
        val job = coroutineContext[Job]
        val reg = job?.invokeOnCompletion { if (it != null) call?.cancel() }
        try {
            run(url, part, approxBytes, onProgress, { c -> call = c }, { job?.isActive != false })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FetchResult.FAILED
        } finally {
            reg?.dispose()
        }
    }

    private fun run(
        url: String,
        part: File,
        approxBytes: Long,
        onProgress: (Long, Long) -> Unit,
        register: (okhttp3.Call) -> Unit,
        alive: () -> Boolean
    ): FetchResult {
        part.parentFile?.mkdirs()
        var offset = ModelStore.resumeOffset(part)
        if (!ModelStore.hasSpace(part.parentFile?.usableSpace ?: 0L, approxBytes, offset)) return FetchResult.NO_SPACE
        val rb = Request.Builder().url(url)
        ModelStore.rangeHeader(offset)?.let { rb.header("Range", it) }
        val call = dl.newCall(rb.build())
        register(call)
        call.execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) return FetchResult.DENIED
            if (resp.code == 416) {
                part.delete()
                return FetchResult.FAILED
            }
            val action = ModelStore.responseAction(resp.code) ?: return FetchResult.FAILED
            if (action == "restart") offset = 0
            val body = resp.body ?: return FetchResult.FAILED
            val len = body.contentLength()
            val total = if (len > 0) offset + len else approxBytes
            var done = offset
            var last = 0L
            FileOutputStream(part, action == "append").use { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (!alive()) return FetchResult.FAILED
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - last > 250) {
                            onProgress(done, total)
                            last = now
                        }
                    }
                }
            }
            onProgress(done, total)
            if (len > 0 && done != total) return FetchResult.BAD_SIZE
        }
        return FetchResult.OK
    }
}
