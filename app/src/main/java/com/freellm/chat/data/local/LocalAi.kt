package com.freellm.chat.data.local

import android.content.Context
import com.freellm.chat.data.SettingsStore
import com.freellm.chat.domain.LOCAL_PROVIDER
import com.freellm.chat.domain.ModelDef
import com.freellm.chat.domain.Target
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

object LocalMode {
    const val OFF = "off"
    const val FALLBACK = "fallback"
    const val ONLY = "only"

    fun normalize(v: String): String = if (v == OFF || v == ONLY) v else FALLBACK
}

class LocalAi(ctx: Context, http: OkHttpClient, private val settings: SettingsStore) {
    val voices = LocalVoiceModels(ctx, http)
    val models = LocalLlmModels(ctx, http)

    @Volatile var selectedModel: String = LocalLlmModel.DEFAULT
    @Volatile var mode: String = LocalMode.FALLBACK

    val llm = LocalLlm(models) { selectedModel }

    fun track(scope: CoroutineScope) {
        scope.launch { settings.localLlmModel.collect { selectedModel = it } }
        scope.launch { settings.localLlmMode.collect { mode = LocalMode.normalize(it) } }
    }

    fun llmReady(): Boolean = mode != LocalMode.OFF && llm.ready()

    fun target(): Target? {
        if (!llmReady()) return null
        val id = llm.modelName().ifEmpty { LocalLlmModel.DEFAULT }
        val model = ModelDef(
            id = id,
            provider = LOCAL_PROVIDER,
            displayName = id,
            priority = 99,
            contextWindow = 4096,
            maxOutput = 512,
            modes = listOf("fast", "smart", "code"),
            reasoning = true
        )
        return Target(
            providerId = LOCAL_PROVIDER,
            providerName = "On-device",
            baseUrl = "local://device",
            headers = emptyMap(),
            apiKey = "",
            model = model,
            providerRank = 99
        )
    }

    suspend fun preload(wantVoice: String?) {
        if (llmReady()) llm.preload()
        if (wantVoice == "local") voices.resolve(settings.voiceLocalVoice.first())?.let { runCatching { LocalTtsRuntime.preload(it) } }
    }
}
