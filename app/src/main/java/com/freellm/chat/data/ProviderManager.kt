package com.freellm.chat.data

import com.freellm.chat.domain.Catalog
import com.freellm.chat.domain.ErrorKind
import com.freellm.chat.domain.LlmException
import com.freellm.chat.domain.ModelDef
import com.freellm.chat.domain.ProviderDef
import com.freellm.chat.domain.Router
import com.freellm.chat.domain.Target
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.time.LocalDate

enum class KeyState { OK, INVALID, FAILING }

data class KeyCheck(val providerName: String, val state: KeyState)

enum class ProviderStatus { NOT_CONFIGURED, READY, FAILED }

data class ProviderUi(
    val def: ProviderDef,
    val status: ProviderStatus,
    val enabled: Boolean,
    val hasKey: Boolean
)

class ProviderManager(
    private val catalog: CatalogRepository,
    private val settings: SettingsStore,
    private val secrets: SecretStore,
    private val client: OpenAiClient,
    private val router: Router,
    private val localAi: com.freellm.chat.data.local.LocalAi? = null
) {
    private val enabledIds: Flow<Set<String>> = combine(
        catalog.catalog,
        settings.enabled,
        settings.keylessOff,
        settings.avoidTraining
    ) { cat, on, off, _ ->
        on + cat.providers.filter { it.keyless && it.id !in off }.map { it.id }
    }

    val providers: Flow<List<ProviderUi>> = combine(
        catalog.catalog,
        enabledIds,
        settings.order,
        settings.statuses,
        secrets.changes
    ) { cat, enabled, order, statuses, _ ->
        val sorted = cat.providers
            .filter { it.available }
            .sortedBy { p -> order.indexOf(p.id).let { if (it < 0) Int.MAX_VALUE else it } }
        sorted.map { p ->
            val has = !secrets.apiKey(p.id).isNullOrBlank()
            val configured = !p.custom || (!secrets.baseUrl(p.id).isNullOrBlank() && !secrets.modelId(p.id).isNullOrBlank())
            val status = when {
                !configured -> ProviderStatus.NOT_CONFIGURED
                !has && !p.keyless -> ProviderStatus.NOT_CONFIGURED
                statuses[p.id] == "fail" -> ProviderStatus.FAILED
                else -> ProviderStatus.READY
            }
            ProviderUi(p, status, p.id in enabled, has)
        }
    }.flowOn(Dispatchers.Default)

    suspend fun warmUp() {
        val top = activeTargets()
            .filter { '#' !in it.providerId }
            .sortedWith(compareBy<Target>({ if (router.stats.samples(it.key) > 0) 0 else 1 }, { it.model.priority }))
            .distinctBy { it.providerId }
            .take(3)
        coroutineScope { top.map { t -> async { client.warm(router.routed(t)) } }.awaitAll() }
    }

    private fun expired(m: ModelDef, today: LocalDate): Boolean {
        val e = m.expiresAt ?: return false
        return try {
            LocalDate.parse(e.take(10)).isBefore(today)
        } catch (ex: Exception) {
            false
        }
    }

    private fun baseFor(p: ProviderDef, custom: String?, proxy: String, accountId: String): Pair<String, String> =
        ProxyRouting.baseFor(p, custom, proxy, accountId)

    private class Built(val key: List<Any?>, val targets: List<Target>)

    @Volatile private var built: Built? = null

    suspend fun activeTargets(): List<Target> = withContext(Dispatchers.Default) {
        val cat = catalog.catalog.value
        val off = settings.keylessOff.first()
        val enabled = settings.enabled.first() + cat.providers.filter { it.keyless && it.id !in off }.map { it.id }
        val avoid = settings.avoidTraining.first()
        val order = settings.order.first()
        val statuses = settings.statuses.first()
        val today = LocalDate.now()
        val proxy = settings.proxyUrl.first()
        val localT = localAi?.target()
        val localOnly = localT != null && localAi?.mode == com.freellm.chat.data.local.LocalMode.ONLY
        val key = listOf(cat, enabled, avoid, order, statuses, today, proxy, secrets.changes.value, localT?.key, localOnly)
        built?.let { if (it.key == key) return@withContext it.targets }
        val remote = buildTargets(cat, enabled, avoid, order, statuses, today, proxy)
        val fresh = when {
            localT == null -> remote
            localOnly -> listOf(localT)
            else -> remote + localT
        }
        built = Built(key, fresh)
        fresh
    }

    private fun buildTargets(
        cat: Catalog,
        enabled: Set<String>,
        avoid: Boolean,
        order: List<String>,
        statuses: Map<String, String>,
        today: LocalDate,
        proxy: String
    ): List<Target> =
        cat.providers
            .filter { it.available && it.id in enabled && statuses[it.id] != "fail" }
            .flatMap { p ->
                val keys = secrets.apiKey(p.id).orEmpty().split('\n').map { it.trim() }.filter { it.isNotEmpty() }
                if (keys.isEmpty() && !p.keyless) {
                    emptyList()
                } else {
                    val rank = order.indexOf(p.id).let { if (it < 0) 99 else it }
                    val (base, alt) = baseFor(p, secrets.baseUrl(p.id), proxy, secrets.accountId(p.id).orEmpty())
                    val pool = if (p.custom) {
                        val mid = secrets.modelId(p.id).orEmpty()
                        if (mid.isBlank() || base.isBlank()) emptyList() else customModels(p, mid)
                    } else {
                        cat.models.filter { it.provider == p.id && !expired(it, today) && !(avoid && it.trainsOnData) }
                    }
                    keys.ifEmpty { listOf("") }.flatMapIndexed { i, key ->
                        val pid = if (i == 0) p.id else p.id + "#" + (i + 1)
                        pool.map { m -> Target(pid, p.name, base, p.headers, key, m, rank, p.perModelLimits, alt, p.sharedLimits, p.resetTz) }
                    }
                }
            }

    private fun customModels(p: ProviderDef, ids: String): List<ModelDef> =
        ids.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().mapIndexed { i, id -> customModel(p, id, 95 + i) }

    private fun customModel(p: ProviderDef, id: String, priority: Int = 95) = ModelDef(
        id = id,
        provider = p.id,
        displayName = id,
        priority = priority,
        contextWindow = 32000,
        vision = looksVision(id),
        modes = listOf("fast", "smart", "code")
    )

    private suspend fun probe(p: ProviderDef, base: String, alt: String, key: String, models: List<ModelDef>): LlmException? {
        var last: LlmException? = null
        val missing = ArrayList<Pair<Target, LlmException>>()
        for (m in models) {
            val t = Target(p.id, p.name, base, p.headers, key, m, altBaseUrl = alt)
            val err = client.test(t)
            if (err == null || err.kind == ErrorKind.RATE_LIMIT) {
                val now = System.currentTimeMillis()
                missing.forEach { (mt, me) -> router.health.onFailure(mt, me, now) }
                return null
            }
            last = err
            if (err.kind == ErrorKind.NOT_FOUND) missing.add(t to err)
            if (err.kind != ErrorKind.NOT_FOUND && err.kind != ErrorKind.SERVER) break
        }
        return last
    }

    suspend fun testAndSave(
        p: ProviderDef,
        key: String,
        baseOverride: String,
        accountId: String,
        modelId: String = ""
    ): LlmException? {
        val typed = key.split(Regex("[\\s,;]+")).filter { it.isNotBlank() }.distinct()
        if (typed.isEmpty() && !p.keyless) return LlmException(ErrorKind.AUTH, 401, message = "empty key")
        val existing = withContext(Dispatchers.IO) { keysOf(p.id) }
        val keys = typed.filter { it !in existing }
        if (existing.size >= MAX_KEYS && keys.isNotEmpty()) return LlmException(ErrorKind.BAD_REQUEST, message = "too many keys")
        val proxy = settings.proxyUrl.first()
        val (base, alt) = baseFor(p, baseOverride, proxy, accountId)
        val models = if (p.custom) {
            val mid = modelId.trim()
            if (base.isBlank() || mid.isEmpty()) return LlmException(ErrorKind.BAD_REQUEST, message = "base url and model id required")
            customModels(p, mid).take(1)
        } else {
            catalog.catalog.value.models
                .filter { it.provider == p.id }
                .sortedBy { it.priority }
                .take(4)
        }
        if (models.isEmpty()) return LlmException(ErrorKind.NOT_FOUND, 404, message = "no models")
        val good = ArrayList<String>()
        var last: LlmException? = null
        for (k in keys.ifEmpty { if (typed.isEmpty()) listOf("") else emptyList() }) {
            val err = probe(p, base, alt, k, models)
            if (err == null) good.add(k) else last = err
        }
        if (good.isNotEmpty() || (typed.isNotEmpty() && keys.isEmpty())) {
            withContext(Dispatchers.IO) {
                secrets.setApiKey(p.id, (existing + good).filter { it.isNotBlank() }.distinct().take(MAX_KEYS).joinToString("\n"))
                secrets.setBaseUrl(
                    p.id,
                    baseOverride.trim().takeUnless { it.trimEnd('/') == p.baseUrl.trimEnd('/') }.orEmpty()
                )
                secrets.setAccountId(p.id, accountId.trim())
                if (p.custom) secrets.setModelId(p.id, modelId.trim())
            }
            settings.setEnabled(p.id, true)
            settings.setKeylessOff(p.id, false)
            settings.setStatus(p.id, "ok")
            router.health.clearProvider(p.id)
            return null
        }
        val hasOld = withContext(Dispatchers.IO) { !secrets.apiKey(p.id).isNullOrBlank() }
        if (hasOld) settings.setStatus(p.id, "fail")
        return last
    }

    suspend fun setEnabled(id: String, on: Boolean) {
        settings.setEnabled(id, on)
        settings.setKeylessOff(id, !on)
        if (on) {
            settings.setStatus(id, "ok")
            router.health.clearProvider(id)
        }
    }

    suspend fun markFailed(id: String) {
        settings.setStatus(id, "fail")
        settings.setEnabled(id, false)
        settings.setKeylessOff(id, true)
    }

    suspend fun setOrder(ids: List<String>) {
        settings.setOrder(ids)
    }

    fun keysOf(id: String): List<String> =
        secrets.apiKey(id).orEmpty().split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    suspend fun removeKeyAt(id: String, index: Int) {
        val left = withContext(Dispatchers.IO) {
            val all = keysOf(id)
            if (index !in all.indices) return@withContext all
            val rest = all.filterIndexed { i, _ -> i != index }
            if (rest.isNotEmpty()) secrets.setApiKey(id, rest.joinToString("\n"))
            rest
        }
        if (left.isEmpty()) removeKey(id) else router.health.clearProvider(id)
    }

    suspend fun removeKey(id: String) {
        withContext(Dispatchers.IO) { secrets.clear(id) }
        val keyless = catalog.catalog.value.providers.firstOrNull { it.id == id }?.keyless == true
        if (!keyless) {
            settings.setEnabled(id, false)
            settings.setStatus(id, null)
        }
        router.health.clearProvider(id)
    }

    suspend fun testAll(): List<KeyCheck> {
        val cat = catalog.catalog.value
        val proxy = settings.proxyUrl.first()
        return coroutineScope {
            cat.providers.filter { it.available }
                .map { p -> async { checkProvider(p, cat, proxy) } }
                .awaitAll()
                .filterNotNull()
        }
    }

    private suspend fun checkProvider(p: ProviderDef, cat: Catalog, proxy: String): KeyCheck? {
        val keys = withContext(Dispatchers.IO) { secrets.apiKey(p.id).orEmpty() }
            .split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val (base, alt) = baseFor(p, secrets.baseUrl(p.id), proxy, secrets.accountId(p.id).orEmpty())
        val models = if (p.custom) {
            val mid = secrets.modelId(p.id).orEmpty()
            if (base.isBlank() || mid.isBlank()) return null
            customModels(p, mid).take(1)
        } else {
            if (keys.isEmpty()) return null
            cat.models.filter { it.provider == p.id }.sortedBy { it.priority }.take(2)
        }
        if (models.isEmpty()) return null
        var worst = KeyState.OK
        for (k in keys.ifEmpty { listOf("") }) {
            val err = probe(p, base, alt, k, models)
            val st = when {
                err == null -> KeyState.OK
                err.kind == ErrorKind.AUTH && err.httpCode == 401 -> KeyState.INVALID
                else -> KeyState.FAILING
            }
            if (st.ordinal > worst.ordinal) worst = st
        }
        return KeyCheck(p.name, worst)
    }

    suspend fun diagnose(id: String): Triple<Int, String, String>? {
        val cat = catalog.catalog.value
        val p = cat.providers.firstOrNull { it.id == id } ?: return null
        val key = withContext(Dispatchers.IO) { secrets.apiKey(id).orEmpty() }.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: return null
        val model = cat.models.filter { it.provider == id }.minByOrNull { it.priority } ?: return null
        val (base, alt) = baseFor(p, secrets.baseUrl(id), settings.proxyUrl.first(), secrets.accountId(id).orEmpty())
        val err = client.test(Target(p.id, p.name, base, p.headers, key, model, altBaseUrl = alt))
        val body = client.redacted(err?.message.orEmpty(), key).take(120)
        return Triple(err?.httpCode ?: 200, model.id, body)
    }

    suspend fun discoverModels(base: String, key: String) = client.listModels(base, key)

    fun baseUrlOf(id: String): String = secrets.baseUrl(id).orEmpty()
    fun modelIdOf(id: String): String = secrets.modelId(id).orEmpty()
    fun accountIdOf(id: String): String = secrets.accountId(id).orEmpty()
}

const val MAX_KEYS = 8

private val VISION_NAME = Regex(
    "llava|vision|minicpm-v|gemma-?[34]|qwen[0-9.]*-?vl|pixtral|internvl|moondream|molmo|smolvlm|gpt-4o|gpt-4\\.1|gpt-5|llama-?4|mistral-small-?3|gemini",
    RegexOption.IGNORE_CASE
)
private val NOT_VISION_NAME = Regex("gemma-?3:(1b|270m)|embed|whisper|tts", RegexOption.IGNORE_CASE)

internal fun looksVision(id: String): Boolean = VISION_NAME.containsMatchIn(id) && !NOT_VISION_NAME.containsMatchIn(id)
