package com.freellm.chat.data.local

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File

enum class TtsKind { VITS, KOKORO }

enum class LocalVoice(
    val id: String,
    val kind: TtsKind,
    val url: String,
    val approxBytes: Long,
    val minRamMb: Int
) {
    KAREEM("kareem", TtsKind.VITS, BASE + "vits-piper-ar_JO-kareem-medium.tar.bz2", 70L shl 20, 1500),
    NABRA("nabra", TtsKind.KOKORO, BASE + "nabra-82m-arabic-int8.tar.bz2", 120L shl 20, 2500);

    val pageUrl: String get() = "https://k2-fsa.github.io/sherpa/onnx/tts/all/Arabic/index.html"

    companion object {
        const val DEFAULT = "kareem"

        fun of(id: String): LocalVoice? = values().firstOrNull { it.id == id }
    }
}

private const val BASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/"

data class VoiceFiles(
    val id: String,
    val kind: TtsKind,
    val model: String,
    val tokens: String,
    val voices: String,
    val dataDir: String,
    val lexicon: String
)

object VoiceLayout {
    fun resolve(voice: LocalVoice, dir: File): VoiceFiles? {
        if (!dir.isDirectory) return null
        val tokens = File(dir, "tokens.txt")
        if (!tokens.isFile) return null
        val onnx = dir.listFiles().orEmpty().filter { it.isFile && it.extension == "onnx" }
        val model = when (voice.kind) {
            TtsKind.KOKORO -> onnx.firstOrNull { it.name == "model.int8.onnx" } ?: onnx.firstOrNull { it.name == "model.onnx" } ?: onnx.firstOrNull()
            TtsKind.VITS -> onnx.firstOrNull { !it.name.endsWith(".int8.onnx") } ?: onnx.firstOrNull()
        } ?: return null
        val voices = File(dir, "voices.bin")
        if (voice.kind == TtsKind.KOKORO && !voices.isFile) return null
        val data = File(dir, "espeak-ng-data")
        val lex = File(dir, "lexicon.txt")
        return VoiceFiles(
            id = voice.id,
            kind = voice.kind,
            model = model.absolutePath,
            tokens = tokens.absolutePath,
            voices = if (voices.isFile) voices.absolutePath else "",
            dataDir = if (data.isDirectory) data.absolutePath else "",
            lexicon = if (lex.isFile) lex.absolutePath else ""
        )
    }
}

class LocalVoiceModels(private val ctx: Context, http: OkHttpClient) {
    private val downloader = Downloader(http)
    private var job: Job? = null

    val progress = MutableStateFlow<LocalProgress?>(null)
    val result = MutableStateFlow<FetchResult?>(null)

    private val root: File get() = File(ctx.filesDir, "local_tts").also { it.mkdirs() }

    fun dir(v: LocalVoice) = File(root, v.id)

    private fun marker(v: LocalVoice) = File(dir(v), ".ok")

    fun installed(v: LocalVoice): Boolean = marker(v).isFile && files(v) != null

    fun files(v: LocalVoice): VoiceFiles? = VoiceLayout.resolve(v, dir(v))

    fun installedIds(): List<String> = LocalVoice.values().filter { installed(it) }.map { it.id }

    fun anyInstalled(): Boolean = LocalVoice.values().any { installed(it) }

    fun resolve(selected: String): VoiceFiles? {
        val v = LocalVoice.of(selected)?.takeIf { installed(it) } ?: LocalVoice.values().firstOrNull { installed(it) } ?: return null
        return files(v)
    }

    fun partialBytes(v: LocalVoice): Long = File(root, v.id + ".part").let { if (it.isFile) it.length() else 0L }

    fun delete(v: LocalVoice) {
        LocalTtsRuntime.release()
        dir(v).deleteRecursively()
        File(root, v.id + ".part").delete()
    }

    fun cancel() {
        job?.cancel()
    }

    fun startDownload(scope: CoroutineScope, v: LocalVoice) {
        if (job?.isActive == true) return
        job = scope.launch {
            progress.value = LocalProgress(v.id, partialBytes(v), v.approxBytes)
            try {
                result.value = install(v)
            } catch (e: CancellationException) {
                throw e
            } finally {
                progress.value = null
            }
        }
    }

    private suspend fun install(v: LocalVoice): FetchResult {
        val part = File(root, v.id + ".part")
        val fetched = downloader.fetch(v.url, part, v.approxBytes) { d, t -> progress.value = LocalProgress(v.id, d, t) }
        if (fetched != FetchResult.OK) return fetched
        progress.value = LocalProgress(v.id, 1, 1, extracting = true)
        return withContext(Dispatchers.IO) {
            val tmp = File(root, v.id + ".tmp")
            val ok = runCatching { TarExtract.bz2(part, tmp) }.getOrDefault(false)
            if (!ok || VoiceLayout.resolve(v, tmp) == null) {
                tmp.deleteRecursively()
                part.delete()
                return@withContext FetchResult.FAILED
            }
            File(tmp, ".ok").writeText("1")
            val target = dir(v)
            target.deleteRecursively()
            val moved = tmp.renameTo(target)
            part.delete()
            if (moved) FetchResult.OK else FetchResult.FAILED
        }
    }
}
