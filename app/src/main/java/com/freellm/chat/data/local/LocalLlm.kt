package com.freellm.chat.data.local

import com.freellm.chat.domain.ChatMsg
import com.freellm.chat.domain.ChatTransport
import com.freellm.chat.domain.ErrorKind
import com.freellm.chat.domain.LOCAL_PROVIDER
import com.freellm.chat.domain.LlmException
import com.freellm.chat.domain.Target
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object LocalPrompt {
    const val HISTORY_CHARS = 2400
    const val SYSTEM_HEAD = 320
    const val SYSTEM_TAIL = 320

    fun compactSystem(system: String): String {
        val s = system.trim()
        if (s.length <= SYSTEM_HEAD + SYSTEM_TAIL) return s
        return s.take(SYSTEM_HEAD).trimEnd() + "\n" + s.takeLast(SYSTEM_TAIL).trimStart()
    }

    fun build(messages: List<ChatMsg>, noThink: Boolean, budget: Int = HISTORY_CHARS): String {
        val system = compactSystem(messages.firstOrNull { it.role == "system" }?.content.orEmpty())
        val turns = messages.filter { it.role == "user" || it.role == "assistant" }
        val kept = ArrayList<ChatMsg>()
        var used = 0
        for (m in turns.asReversed()) {
            val len = m.content.length
            if (kept.isNotEmpty() && used + len > budget) break
            kept.add(m)
            used += len
            if (used >= budget) break
        }
        kept.reverse()
        val sb = StringBuilder()
        if (noThink) sb.append("/no_think\n")
        if (system.isNotEmpty()) sb.append(system).append("\n\n")
        if (kept.size <= 1) {
            sb.append(kept.firstOrNull()?.content?.take(budget).orEmpty())
        } else {
            sb.append("Conversation so far:\n")
            for (i in 0 until kept.lastIndex) {
                val m = kept[i]
                sb.append(if (m.role == "user") "User: " else "Assistant: ").append(m.content.trim()).append("\n")
            }
            sb.append("\nReply to the last message.\nUser: ").append(kept.last().content.trim())
        }
        return sb.toString()
    }
}

object LocalLlmRuntime {
    private const val IDLE_MS = 120_000L
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var engine: Engine? = null
    private var loadedPath: String? = null
    private var idle: Job? = null

    fun available(): Boolean = runCatching { Class.forName("com.google.ai.edge.litertlm.Engine") }.isSuccess

    fun stream(path: String, prompt: String): Flow<String> = flow {
        lock.withLock {
            idle?.cancel()
            val eng = ensure(path)
            try {
                eng.createConversation().use { conv ->
                    conv.sendMessageAsync(prompt).collect { emit(it.toString()) }
                }
            } finally {
                scheduleRelease()
            }
        }
    }.flowOn(Dispatchers.Default)

    suspend fun preload(path: String) {
        lock.withLock {
            idle?.cancel()
            kotlinx.coroutines.withContext(Dispatchers.Default) { ensure(path) }
            scheduleRelease()
        }
    }

    fun release() {
        idle?.cancel()
        runCatching { engine?.close() }
        engine = null
        loadedPath = null
    }

    private fun scheduleRelease() {
        idle?.cancel()
        idle = scope.launch {
            delay(IDLE_MS)
            lock.withLock { release() }
        }
    }

    private fun ensure(path: String): Engine {
        val current = engine
        if (current != null && loadedPath == path) return current
        release()
        val created = Engine(EngineConfig(modelPath = path))
        created.initialize()
        engine = created
        loadedPath = path
        return created
    }
}

class LocalLlm(
    private val models: LocalLlmModels,
    private val selected: () -> String
) {
    fun ready(): Boolean = LocalLlmRuntime.available() && models.resolve(selected()) != null

    fun stream(messages: List<ChatMsg>): Flow<String> = flow {
        val sel = selected()
        val file = models.resolve(sel)
            ?: throw LlmException(ErrorKind.NOT_FOUND, 404, message = "local model missing")
        val prompt = LocalPrompt.build(messages, noThink = models.thinks(sel))
        LocalLlmRuntime.stream(file.absolutePath, prompt).collect { emit(it) }
    }

    suspend fun preload() {
        val file = models.resolve(selected()) ?: return
        runCatching { LocalLlmRuntime.preload(file.absolutePath) }
    }

    fun modelName(): String = models.resolveId(selected()).orEmpty()
}

class HybridTransport(private val remote: ChatTransport, private val local: LocalLlm) : ChatTransport {
    override fun stream(target: Target, messages: List<ChatMsg>, maxTokens: Int?): Flow<String> =
        if (target.providerId == LOCAL_PROVIDER) local.stream(messages) else remote.stream(target, messages, maxTokens)

    override fun stream(target: Target, messages: List<ChatMsg>, maxTokens: Int?, temperature: Double?): Flow<String> =
        if (target.providerId == LOCAL_PROVIDER) local.stream(messages) else remote.stream(target, messages, maxTokens, temperature)

    override fun stream(target: Target, messages: List<ChatMsg>, maxTokens: Int?, temperature: Double?, fast: Boolean): Flow<String> =
        if (target.providerId == LOCAL_PROVIDER) local.stream(messages) else remote.stream(target, messages, maxTokens, temperature, fast)
}
