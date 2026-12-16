package com.freellm.chat.data.local

import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class PcmAudio(val samples: FloatArray, val sampleRate: Int)

object LocalTtsRuntime {
    private const val IDLE_MS = 90_000L
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var tts: OfflineTts? = null
    private var loaded: String? = null
    private var idle: Job? = null

    fun available(): Boolean = runCatching { Class.forName("com.k2fsa.sherpa.onnx.OfflineTts") }.isSuccess

    suspend fun generate(files: VoiceFiles, text: String, speed: Float): PcmAudio = lock.withLock {
        idle?.cancel()
        val engine = ensure(files)
        val audio = engine.generate(text = text, sid = 0, speed = speed)
        scheduleRelease()
        PcmAudio(audio.samples, audio.sampleRate)
    }

    suspend fun preload(files: VoiceFiles) {
        lock.withLock {
            idle?.cancel()
            ensure(files)
            scheduleRelease()
        }
    }

    fun release() {
        idle?.cancel()
        runCatching { tts?.release() }
        tts = null
        loaded = null
    }

    private fun scheduleRelease() {
        idle?.cancel()
        idle = scope.launch {
            delay(IDLE_MS)
            lock.withLock { release() }
        }
    }

    private fun ensure(files: VoiceFiles): OfflineTts {
        val current = tts
        if (current != null && loaded == files.id) return current
        release()
        val created = OfflineTts(config = config(files))
        tts = created
        loaded = files.id
        return created
    }

    internal fun threads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

    private fun config(f: VoiceFiles): OfflineTtsConfig {
        val model = when (f.kind) {
            TtsKind.VITS -> OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = f.model,
                    lexicon = f.lexicon,
                    tokens = f.tokens,
                    dataDir = f.dataDir
                ),
                numThreads = threads(),
                debug = false,
                provider = "cpu"
            )
            TtsKind.KOKORO -> {
                val kokoro = OfflineTtsKokoroModelConfig(
                    model = f.model,
                    voices = f.voices,
                    tokens = f.tokens,
                    dataDir = f.dataDir,
                    lexicon = f.lexicon
                )
                setLang(kokoro, "ar")
                OfflineTtsModelConfig(kokoro = kokoro, numThreads = threads(), debug = false, provider = "cpu")
            }
        }
        return OfflineTtsConfig(model = model)
    }

    private fun setLang(target: Any, lang: String) {
        runCatching { target.javaClass.getMethod("setLang", String::class.java).invoke(target, lang) }
    }
}
