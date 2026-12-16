package com.freellm.chat.data.local

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File

enum class LocalLlmModel(
    val id: String,
    val repo: String,
    val file: String,
    val approxBytes: Long,
    val minRamMb: Int,
    val thinks: Boolean
) {
    QWEN3_06B("qwen3_06b", "litert-community/Qwen3-0.6B", "Qwen3-0.6B.litertlm", 586L shl 20, 2500, true),
    GEMMA4_E2B("gemma4_e2b", "litert-community/gemma-4-E2B-it-litert-lm", "gemma-4-E2B-it.litertlm", 2600L shl 20, 6000, false);

    val url: String get() = "https://huggingface.co/$repo/resolve/main/$file"
    val pageUrl: String get() = "https://huggingface.co/$repo"

    companion object {
        const val DEFAULT = "qwen3_06b"
        const val CUSTOM = "custom"

        fun of(id: String): LocalLlmModel? = values().firstOrNull { it.id == id }

        fun recommended(ramMb: Int): LocalLlmModel =
            if (ramMb >= GEMMA4_E2B.minRamMb) GEMMA4_E2B else QWEN3_06B
    }
}

class LocalLlmModels(private val ctx: Context, http: OkHttpClient) {
    private val downloader = Downloader(http)
    private var job: Job? = null

    val progress = MutableStateFlow<LocalProgress?>(null)
    val result = MutableStateFlow<FetchResult?>(null)

    private val dir: File get() = File(ctx.filesDir, "local_llm").also { it.mkdirs() }

    fun file(m: LocalLlmModel) = File(dir, m.file)

    fun customFile() = File(dir, "custom.litertlm")

    fun installed(m: LocalLlmModel) = file(m).let { it.isFile && it.length() > 0 }

    fun hasCustom() = customFile().let { it.isFile && it.length() > 0 }

    fun installedIds(): List<String> =
        LocalLlmModel.values().filter { installed(it) }.map { it.id } + if (hasCustom()) listOf(LocalLlmModel.CUSTOM) else emptyList()

    fun anyInstalled(): Boolean = installedIds().isNotEmpty()

    fun resolveId(selected: String): String? =
        if (selected in installedIds()) selected else installedIds().firstOrNull()

    fun resolve(selected: String): File? {
        val id = resolveId(selected) ?: return null
        return if (id == LocalLlmModel.CUSTOM) customFile() else LocalLlmModel.of(id)?.let { file(it) }
    }

    fun thinks(selected: String): Boolean = resolveId(selected)?.let { LocalLlmModel.of(it)?.thinks } ?: false

    fun partialBytes(m: LocalLlmModel): Long = File(dir, m.file + ".part").let { if (it.isFile) it.length() else 0L }

    fun delete(m: LocalLlmModel) {
        LocalLlmRuntime.release()
        file(m).delete()
        File(dir, m.file + ".part").delete()
    }

    fun deleteCustom() {
        LocalLlmRuntime.release()
        customFile().delete()
    }

    fun cancel() {
        job?.cancel()
    }

    fun startDownload(scope: CoroutineScope, m: LocalLlmModel) {
        if (job?.isActive == true) return
        job = scope.launch {
            progress.value = LocalProgress(m.id, partialBytes(m), m.approxBytes)
            try {
                result.value = fetch(m)
            } catch (e: CancellationException) {
                throw e
            } finally {
                progress.value = null
            }
        }
    }

    private suspend fun fetch(m: LocalLlmModel): FetchResult {
        val part = File(dir, m.file + ".part")
        val r = downloader.fetch(m.url, part, m.approxBytes) { d, t -> progress.value = LocalProgress(m.id, d, t) }
        if (r != FetchResult.OK) return r
        return withContext(Dispatchers.IO) {
            file(m).delete()
            if (part.renameTo(file(m))) FetchResult.OK else FetchResult.FAILED
        }
    }

    suspend fun importCustom(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val tmp = File(dir, "custom.part")
        val ok = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { out -> input.copyTo(out) }
            } ?: return@runCatching false
            tmp.length() > MIN_BYTES
        }.getOrDefault(false)
        if (ok) {
            customFile().delete()
            tmp.renameTo(customFile())
        } else tmp.delete()
        ok
    }

    companion object {
        const val MIN_BYTES = 1L shl 20
    }
}
