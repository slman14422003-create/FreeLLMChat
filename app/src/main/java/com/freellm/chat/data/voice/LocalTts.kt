package com.freellm.chat.data.voice

import com.freellm.chat.data.local.LocalTtsRuntime
import com.freellm.chat.data.local.LocalVoiceModels
import com.freellm.chat.data.local.PcmAudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LocalTts(
    private val models: LocalVoiceModels,
    private val voice: () -> String,
    private val speed: () -> Float
) : CloudTts {
    override val id = "local"
    override val ext = "wav"
    override val maxChars = 220

    override fun voiceFor(text: String): String = voice() + "@" + speed()

    override suspend fun synth(text: String): ByteArray = withContext(Dispatchers.Default) {
        val files = models.resolve(voice()) ?: throw TtsException(404, "local voice missing")
        val audio = try {
            LocalTtsRuntime.generate(files, text, speed())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw TtsException(500, e.message.orEmpty())
        }
        toWav(audio)
    }

    companion object {
        fun toWav(audio: PcmAudio): ByteArray = WavWriter.pcm16Mono(pcm16(audio.samples), audio.sampleRate)

        fun pcm16(samples: FloatArray): ByteArray {
            val out = ByteArray(samples.size * 2)
            for (i in samples.indices) {
                val v = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt()
                out[i * 2] = v.toByte()
                out[i * 2 + 1] = (v shr 8).toByte()
            }
            return out
        }
    }
}
