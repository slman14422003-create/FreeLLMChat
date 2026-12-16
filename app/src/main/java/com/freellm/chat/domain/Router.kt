@file:OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)

package com.freellm.chat.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.SocketTimeoutException
import kotlin.math.max
import kotlin.math.min

data class RouterConfig(
    val defaultCooldownMs: Long = 60_000,
    val maxCooldownMs: Long = 3_600_000,
    val failureThreshold: Int = 3,
    val firstTokenTimeoutMs: Long = 10_000,
    val idleTimeoutMs: Long = 20_000,
    val restartBelowChars: Int = 20,
    val hedgeMs: Long = 0,
    val reasoningFactor: Int = 2,
    val minFirstTokenMs: Long = 8_000,
    val maxFirstTokenMs: Long = 35_000,
    val minIdleMs: Long = 6_000,
    val maxIdleMs: Long = 25_000,
    val fastFirstTokenMs: Long = 6_000,
    val blipDelayMs: Long = 400,
    val minSamples: Int = 5
)

sealed class ModelHealth {
    data object Ready : ModelHealth()
    data class Cooling(val untilMs: Long) : ModelHealth()
    data object Dead : ModelHealth()
    data object ProviderDown : ModelHealth()
}

class Health(private val config: RouterConfig) {
    private val modelFails = HashMap<String, Int>()
    private val modelUntil = HashMap<String, Long>()
    private val modelBackoff = HashMap<String, Int>()
    private val providerUntil = HashMap<String, Long>()
    private val providerBackoff = HashMap<String, Int>()
    private val dead = HashMap<String, Long>()
    private val authFailed = HashSet<String>()
    private val transientKeys = HashSet<String>()
    private val lastOk = HashMap<String, Long>()
    private val forbidden = HashMap<String, Int>()
    private val everOk = HashSet<String>()

    private fun cooldown(retryAfterSec: Long?, n: Int): Long {
        if (retryAfterSec != null && retryAfterSec > 0) {
            return min(retryAfterSec * 1000, config.maxCooldownMs)
        }
        val shift = min(n, 20)
        return min(config.defaultCooldownMs * (1L shl shift), config.maxCooldownMs)
    }

    @Synchronized
    fun blockedUntil(t: Target, now: Long): Long? {
        if (t.providerId in authFailed) return Long.MAX_VALUE
        val deadUntil = dead[t.key] ?: 0L
        if (deadUntil > now) return deadUntil
        val until = max(providerUntil[t.providerId] ?: 0L, modelUntil[t.key] ?: 0L)
        return if (until > now) until else null
    }

    @Synchronized
    fun state(t: Target, now: Long): ModelHealth {
        if (t.providerId in authFailed) return ModelHealth.ProviderDown
        if ((dead[t.key] ?: 0L) > now) return ModelHealth.Dead
        val until = max(providerUntil[t.providerId] ?: 0L, modelUntil[t.key] ?: 0L)
        return if (until > now) ModelHealth.Cooling(until) else ModelHealth.Ready
    }

    @Synchronized
    fun forbiddenCount(providerId: String): Int = forbidden[providerId] ?: 0

    @Synchronized
    fun onSuccess(t: Target, now: Long = Long.MIN_VALUE) {
        if (now != Long.MIN_VALUE) lastOk[t.key] = now
        everOk.add(t.key)
        dead.remove(t.key)
        if (forbidden.remove(t.providerId) != null) providerUntil.remove(t.providerId)
        modelFails.remove(t.key)
        modelBackoff.remove(t.key)
        providerBackoff.remove(t.providerId)
    }

    @Synchronized
    fun onFailure(t: Target, ex: LlmException, now: Long) {
        when (ex.kind) {
            ErrorKind.RATE_LIMIT, ErrorKind.PAYMENT -> {
                if (t.perModelLimits) {
                    val n = modelBackoff[t.key] ?: 0
                    modelUntil[t.key] = now + cooldown(ex.retryAfterSec, n)
                    modelBackoff[t.key] = n + 1
                } else {
                    val n = providerBackoff[t.providerId] ?: 0
                    providerUntil[t.providerId] = now + cooldown(ex.retryAfterSec, n)
                    providerBackoff[t.providerId] = n + 1
                }
            }
            ErrorKind.AUTH -> if (ex.httpCode == 403) {
                forbidden[t.providerId] = (forbidden[t.providerId] ?: 0) + 1
                providerUntil[t.providerId] = now + FORBIDDEN_COOLDOWN_MS
            } else {
                authFailed.add(t.providerId)
            }
            ErrorKind.POLICY -> authFailed.add(t.providerId)
            ErrorKind.REGION -> Unit
            ErrorKind.NOT_FOUND -> { dead[t.key] = now + DEAD_MS }
            else -> {
                if (ex.kind == ErrorKind.SERVER && ex.httpCode == 503) {
                    modelUntil[t.key] = now + UNAVAILABLE_COOLDOWN_MS
                    transientKeys.add(t.key)
                    return
                }
                val recentlyOk = lastOk[t.key]?.let { now - it in 0..RECENT_OK_MS } == true
                val weight = when {
                    ex.kind == ErrorKind.TIMEOUT -> if (recentlyOk) 1 else 3
                    ex.kind == ErrorKind.INTERRUPTED -> 3
                    else -> 1
                }
                val f = (modelFails[t.key] ?: 0) + weight
                if (f >= config.failureThreshold) {
                    val n = modelBackoff[t.key] ?: 0
                    val len = cooldown(null, n)
                    val capped = if (t.key !in everOk && n == 0) min(len, NEVER_OK_COOLDOWN_MS) else len
                    modelUntil[t.key] = now + capped
                    modelBackoff[t.key] = n + 1
                    modelFails[t.key] = 0
                    transientKeys.add(t.key)
                } else {
                    modelFails[t.key] = f
                }
            }
        }
    }

    @Synchronized
    fun clearTransient(): Boolean {
        val any = transientKeys.isNotEmpty() || modelFails.isNotEmpty()
        transientKeys.forEach {
            modelUntil.remove(it)
            modelBackoff.remove(it)
        }
        transientKeys.clear()
        modelFails.clear()
        return any
    }

    @Synchronized
    fun onNetworkChange() {
        clearTransient()
        modelBackoff.replaceAll { _, v -> min(v, 1) }
        providerBackoff.replaceAll { _, v -> min(v, 1) }
    }

    @Synchronized
    fun export(now: Long): String = buildString {
        for ((k, u) in modelUntil) if (u > now) append("m\t").append(k).append('\t').append(u).append('\t').append(modelBackoff[k] ?: 0).append('\n')
        for ((k, u) in providerUntil) if (u > now) append("p\t").append(k).append('\t').append(u).append('\t').append(providerBackoff[k] ?: 0).append('\n')
        for ((k, u) in dead) if (u > now) append("d\t").append(k).append('\t').append(u).append('\n')
        for (k in everOk) append("o\t").append(k).append('\n')
    }

    @Synchronized
    fun import(raw: String, now: Long) {
        for (line in raw.lineSequence()) {
            val f = line.split('\t')
            when (f.firstOrNull()) {
                "m" -> if (f.size >= 4) {
                    val u = f[2].toLongOrNull() ?: continue
                    if (u > now) {
                        modelUntil[f[1]] = u
                        modelBackoff[f[1]] = f[3].toIntOrNull() ?: 0
                        transientKeys.add(f[1])
                    }
                }
                "p" -> if (f.size >= 4) {
                    val u = f[2].toLongOrNull() ?: continue
                    if (u > now) {
                        providerUntil[f[1]] = u
                        providerBackoff[f[1]] = f[3].toIntOrNull() ?: 0
                    }
                }
                "d" -> if (f.size >= 3) {
                    val u = f[2].toLongOrNull() ?: continue
                    if (u > now) dead[f[1]] = u
                }
                "o" -> if (f.size >= 2) everOk.add(f[1])
            }
        }
    }

    @Synchronized
    fun clearProvider(id: String) {
        fun mine(k: String): Boolean = k == id || k.startsWith("$id#")
        authFailed.removeAll { mine(it) }
        providerUntil.keys.removeAll { mine(it) }
        providerBackoff.keys.removeAll { mine(it) }
        forbidden.keys.removeAll { mine(it) }
        modelUntil.keys.removeAll { mine(it.substringBefore('/')) }
        modelBackoff.keys.removeAll { mine(it.substringBefore('/')) }
        modelFails.keys.removeAll { mine(it.substringBefore('/')) }
        dead.keys.removeAll { mine(it.substringBefore('/')) }
        transientKeys.removeAll { mine(it.substringBefore('/')) }
    }

    @Synchronized
    fun reset() {
        modelFails.clear()
        modelUntil.clear()
        modelBackoff.clear()
        providerUntil.clear()
        providerBackoff.clear()
        dead.clear()
        authFailed.clear()
        transientKeys.clear()
        lastOk.clear()
        forbidden.clear()
    }

    private companion object {
        const val FORBIDDEN_COOLDOWN_MS = 60_000L
        const val DEAD_MS = 1_800_000L
        const val RECENT_OK_MS = 600_000L
        const val NEVER_OK_COOLDOWN_MS = 20_000L
        const val UNAVAILABLE_COOLDOWN_MS = 20_000L
    }
}

object ContextTrimmer {
    private const val SHORT_RESULT = 700

    const val LATIN_CHARS_PER_TOKEN = 3.5
    const val ARABIC_CHARS_PER_TOKEN = 2.2

    fun charsPerToken(s: String): Double {
        if (s.isEmpty()) return LATIN_CHARS_PER_TOKEN
        var ar = 0
        for (c in s) if (c in '\u0600'..'\u06FF') ar++
        if (ar == 0) return LATIN_CHARS_PER_TOKEN
        val share = ar.toDouble() / s.length
        return 1.0 / (share / ARABIC_CHARS_PER_TOKEN + (1.0 - share) / LATIN_CHARS_PER_TOKEN)
    }

    fun estimate(s: String): Int {
        if (s.isEmpty()) return 4
        var ar = 0
        for (c in s) if (c in '\u0600'..'\u06FF') ar++
        val latin = s.length - ar
        return Math.ceil(ar / ARABIC_CHARS_PER_TOKEN + latin / LATIN_CHARS_PER_TOKEN).toInt() + 4
    }

    fun cost(m: ChatMsg): Int = estimate(m.content) + m.images.size * 1200

    private fun isRealUser(m: ChatMsg): Boolean = m.role == "user" && !m.content.trimStart().startsWith("<tool_result")

    private fun shorten(m: ChatMsg): ChatMsg {
        val c = m.content
        if (m.role != "user" || !c.trimStart().startsWith("<tool_result") || c.length <= SHORT_RESULT) return m
        return m.copy(content = c.take(SHORT_RESULT).trimEnd() + "\n[shortened]\n</tool_result>")
    }

    fun trim(msgs: List<ChatMsg>, window: Int, reserve: Int, keepLast: Int = 1): List<ChatMsg> {
        val budget = window - reserve
        val system = msgs.filter { it.role == "system" }
        val rest = msgs.filter { it.role != "system" }.toMutableList()
        val systemCost = system.sumOf { cost(it) }
        fun total(): Int = systemCost + rest.sumOf { cost(it) }
        var i = 0
        while (i < rest.size - keepLast && total() > budget) {
            rest[i] = shorten(rest[i])
            i++
        }
        val anchor = rest.lastOrNull { isRealUser(it) }
        while (rest.size > keepLast && total() > budget) {
            if (anchor != null && rest.first() === anchor) {
                val room = rest.size - 1 - keepLast
                if (room >= 2) {
                    rest.removeAt(1)
                    rest.removeAt(1)
                } else if (room == 1) {
                    rest.removeAt(1)
                } else {
                    break
                }
            } else {
                rest.removeAt(0)
            }
        }
        while (rest.size > keepLast && rest.first().role != "user") rest.removeAt(0)
        return system + rest
    }
}

internal fun baseProviderId(t: Target): String = t.providerId.substringBefore('#')

internal fun baseKey(t: Target): String = baseProviderId(t) + "/" + t.model.id

internal fun groupKeys(list: List<Target>): List<Target> {
    val out = ArrayList<Target>(list.size)
    val seen = BooleanArray(list.size)
    for (i in list.indices) {
        if (seen[i]) continue
        seen[i] = true
        out.add(list[i])
        val k = baseKey(list[i])
        for (j in i + 1 until list.size) {
            if (!seen[j] && baseKey(list[j]) == k) {
                seen[j] = true
                out.add(list[j])
            }
        }
    }
    return out
}

private class Chunk(val text: String?, val error: Throwable?)

private class Lane(val t: Target, val ch: ReceiveChannel<Chunk>, val opened: Long)

private const val CONTINUE_PROMPT =
    "Continue your previous reply exactly where it stopped. Do not repeat anything and do not add an introduction."
private const val TOOL_CUT_PROMPT =
    "Your previous reply stopped while you were writing a tool block, so that block was discarded. Write the complete tool block again from its first character, or the final answer if no tool is needed."
private const val HOLD_CHARS = 160
private const val QUALITY_CHECK_CHARS = 200
private const val TAIL_CHARS = 200
private const val ALERT_AT = 0.8
private const val PROACTIVE_AT = 0.9
private const val DAY_MS = 86_400_000L
private const val FAST_MIN_MS = 5_000L
private const val FAST_MAX_MS = 7_000L
private const val HEDGE_HEADROOM = 0.5
private const val HEDGE_FIRST_MS = 1_500L
private const val HEDGE_MIN_MS = 1_200L
private const val HEDGE_MAX_MS = 2_500L
private const val HEDGE_PICK_PRESSURE = 0.8
private const val SLOW_FIRST_TOKEN_MS = 6_000L
private const val VISION_EXTRA_MS = 15_000L

class Router(
    private val transport: ChatTransport,
    private val config: RouterConfig = RouterConfig(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    val limiter: UsageLimiter = UsageLimiter(),
    val failLog: FailureLog = FailureLog()
) {
    val health = Health(config)
    val stats = ModelStats()
    val routes = RouteState(clock)
    var onOutcome: ((String, Boolean, Long?) -> Unit)? = null
    var onStateChanged: (() -> Unit)? = null
    private val alerted = HashSet<String>()
    @Volatile var hedgeMs: Long = config.hedgeMs
    @Volatile var forceHedge: Boolean = false

    fun snapshot(now: Long = clock()): String = "#stats\n" + stats.export(now) + "#health\n" + health.export(now)

    fun restore(raw: String, now: Long = clock()) {
        val i = raw.indexOf("#health\n")
        val statsPart = raw.substringAfter("#stats\n", "").let { if (i >= 0) it.substringBefore("#health\n") else it }
        val healthPart = if (i >= 0) raw.substring(i + 8) else ""
        stats.import(statsPart, now)
        health.import(healthPart, now)
    }

    fun onNetworkChange() {
        health.onNetworkChange()
        routes.reset()
        onStateChanged?.invoke()
    }

    internal fun order(req: RouteRequest): List<Target> {
        val pool = if (req.needsVision) req.candidates.filter { it.model.vision } else req.candidates
        if (req.mode == ChatMode.PINNED) return pool.filter { baseKey(it) == req.pinnedKey }
        val wanted = when (req.mode) {
            ChatMode.FAST -> "fast"
            ChatMode.SMART -> "smart"
            ChatMode.CODE -> "code"
            else -> null
        }
        return localLast(groupKeys(pool.sortedWith(
            compareBy<Target>(
                { if (req.adaptive && stats.lastResort(it.key)) 1 else 0 },
                { if (req.estimatedTokens > 0 && !RequestFitter.fits(it, req.estimatedTokens)) 1 else 0 },
                { if (req.adaptive && slow(it)) 1 else 0 },
                { if (req.preferredKey != null && it.key == req.preferredKey && steady(it)) 0 else 1 },
                { if (req.proactive && limiter.pressure(it, clock()) >= PROACTIVE_AT) 1 else 0 },
                { if (req.fast && it.model.reasoning) 1 else 0 },
                { if (wanted != null && wanted in it.model.modes) 0 else 1 },
                { -ModelCaps.matches(it.model, req.wantCaps) },
                { if (req.adaptive) stats.failTier(it.key) else 0 },
                { if (stats.samples(it.key) >= config.minSamples) -req.rating(it.key).coerceIn(-3, 3) else 0 },
                { if (req.adaptive && stats.samples(it.key) >= config.minSamples) stats.latencyBucket(it.key) else 0 },
                { it.model.priority },
                { -req.rating(it.key).coerceIn(-3, 3) },
                { if (req.adaptive) stats.latencyBucket(it.key) else 0 },
                { it.providerRank }
            )
        )))
    }

    var localFirst: () -> Boolean = { false }

    private fun localLast(list: List<Target>): List<Target> {
        val local = list.filter { it.providerId == LOCAL_PROVIDER }
        if (local.isEmpty() || local.size == list.size) return list
        val rest = list.filter { it.providerId != LOCAL_PROVIDER }
        return if (localFirst()) local + rest else rest + local
    }

    private fun slow(t: Target): Boolean =
        stats.samples(t.key) >= config.minSamples && (stats.latencyMs(t.key) ?: 0L) > SLOW_FIRST_TOKEN_MS

    private fun steady(t: Target): Boolean {
        val now = clock()
        return health.blockedUntil(t, now) == null && limiter.blockedUntil(t, now) == null && stats.failTier(t.key) == 0
    }

    private fun firstTokenMs(t: Target, fast: Boolean): Long {
        val p95 = stats.p95(t.key)
        if (fast) {
            val derived = if (p95 != null) p95 * 3 / 2 else config.fastFirstTokenMs
            return derived.coerceIn(FAST_MIN_MS, FAST_MAX_MS)
        }
        val factor = if (t.model.reasoning) config.reasoningFactor.toLong() else 1L
        if (p95 == null) return config.firstTokenTimeoutMs * factor
        return (p95 * 5 / 2).coerceIn(config.minFirstTokenMs * factor, config.maxFirstTokenMs * factor)
    }

    private fun idleMs(t: Target): Long {
        val p95 = stats.p95(t.key)
        val factor = if (t.model.reasoning) config.reasoningFactor.toLong() else 1L
        if (p95 == null) return config.idleTimeoutMs * factor
        return p95.coerceIn(config.minIdleMs * factor, config.maxIdleMs * factor)
    }

    val hedgeLosses = java.util.concurrent.atomic.AtomicInteger(0)

    fun minPressure(targets: List<Target>): Double = targets.minOfOrNull { limiter.pressure(it, clock()) } ?: 0.0

    internal fun hedgeAllowed(t: Target): Boolean =
        !HedgePolicy.restricted(t.model.rpm, t.model.rpd) || limiter.pressure(t, clock()) < HEDGE_HEADROOM

    private fun hedgeDelay(t: Target, firstMessage: Boolean): Long {
        if (firstMessage) return HEDGE_FIRST_MS
        val ref = stats.p95(t.key) ?: stats.latencyMs(t.key)?.times(2) ?: HEDGE_FIRST_MS
        return (ref * 6 / 10).coerceIn(HEDGE_MIN_MS, HEDGE_MAX_MS)
    }

    private fun pickHedge(ordered: List<Target>, t: Target, consumed: Set<String>, sameProviderOk: Boolean): Target? {
        val rest = ordered.dropWhile { it.key != t.key }.drop(1).filter {
            it.key !in consumed && it.providerId != LOCAL_PROVIDER && health.blockedUntil(it, clock()) == null && limiter.blockedUntil(it, clock()) == null &&
                limiter.pressure(it, clock()) < HEDGE_PICK_PRESSURE &&
                (routes.directAllowed(it) || routes.route(it) == NetRoute.WORKER)
        }
        val other = rest.firstOrNull { baseProviderId(it) != baseProviderId(t) }
        return other ?: if (sameProviderOk) rest.firstOrNull() else null
    }

    private fun sendTarget(t: Target): Target =
        if (t.hasWorker && routes.route(t) == NetRoute.WORKER) t.viaWorker() else t

    fun routed(t: Target): Target = sendTarget(t)

    fun report(t: Target, ex: LlmException?) {
        if (ex == null) {
            health.onSuccess(t, clock())
            stats.onOk(t.key)
            if (t.via == NetRoute.WORKER) routes.onWorkerSuccess(t.providerId) else routes.onDirectSuccess(t.providerId)
            onStateChanged?.invoke()
            return
        }
        val rk = routeKind(ex)
        var deferred = false
        if (rk && t.via == NetRoute.DIRECT) {
            routes.onDirectFailure(t.providerId, ex.kind)
            deferred = t.hasWorker
        } else if (rk && t.via == NetRoute.WORKER) {
            routes.onWorkerFailure(t.providerId)
        }
        failLog.add(clock(), t.providerName, ex.kind.name, failDetail(t, ex))
        if (!deferred) {
            health.onFailure(t, ex, clock())
            stats.onFail(t.key)
        }
        onStateChanged?.invoke()
    }

    private fun buildMessages(req: RouteRequest, t: Target, partial: String, toolCut: Boolean = false): List<ChatMsg> {
        var msgs = req.messages
        var keep = 1
        val visible = ThinkSplit.strip(partial)
        if (visible.isNotBlank()) {
            msgs = msgs + ChatMsg("assistant", visible) + ChatMsg("user", if (toolCut) CONTINUE_PROMPT + " " + TOOL_CUT_PROMPT else CONTINUE_PROMPT)
            keep = 2
        }
        val window = t.model.contextWindow
        val reserve = min(4096, window / 4)
        return ContextTrimmer.trim(msgs, window, reserve, keep)
    }

    fun classify(e: Throwable): LlmException = when (e) {
        is LlmException -> e
        is SocketTimeoutException -> LlmException(ErrorKind.TIMEOUT, message = "timeout")
        is IOException -> LlmException(ErrorKind.NETWORK, message = "network")
        else -> LlmException(ErrorKind.SERVER, message = e.javaClass.simpleName)
    }

    private fun failure(reasons: List<FailReason>, soonest: Long, now: Long, pinned: Boolean): RouteEvent.Failed {
        val retry = if (soonest != Long.MAX_VALUE) max(1L, (soonest - now + 999) / 1000) else null
        val text = reasons.joinToString("; ") { it.provider + ":" + (it.error?.name ?: it.reason.name) } +
            (if (retry != null) " retry=" + retry + "s" else "")
        return RouteEvent.Failed(text, pinned, FailKind.ALL_FAILED, reasons, retry)
    }

    fun stream(req: RouteRequest): Flow<RouteEvent> = runOnce(req, true)

    private fun runOnce(req: RouteRequest, again: Boolean): Flow<RouteEvent> = flow {
        val pinned = req.mode == ChatMode.PINNED
        val ordered = order(req)
        if (ordered.isEmpty()) {
            val none = when {
                req.needsVision && req.candidates.isNotEmpty() -> FailKind.NO_VISION
                pinned -> FailKind.PINNED_MISSING
                else -> FailKind.NO_PROVIDER
            }
            emit(RouteEvent.Failed(none.name, pinned, none))
            return@flow
        }
        val partial = StringBuilder()
        val reasons = LinkedHashMap<String, FailReason>()
        var shown: Target? = null
        var soonest = Long.MAX_VALUE
        var qualityRetried = false
        var toolCut = false
        val consumed = HashSet<String>()
        val queue = ArrayList<Target>(ordered)
        val deferred = LinkedHashMap<String, Target>()
        val workerDead = HashSet<String>()
        var pass2 = false
        var qi = 0
        var attempts = 0

        suspend fun fail(tt: Target, ex: LlmException, gotText: Boolean): Boolean {
            val rk = routeKind(ex) && !gotText
            if (rk && tt.via == NetRoute.DIRECT) {
                routes.onDirectFailure(tt.providerId, ex.kind)
                if (tt.hasWorker) {
                    reasons[tt.providerName] = FailReason(tt.providerName, ReasonKind.ERROR, ex.kind)
                    failLog.add(clock(), tt.providerName, ex.kind.name, failDetail(tt, ex))
                    limiter.refund(tt, clock())
                    deferred.putIfAbsent(tt.key, tt)
                    onStateChanged?.invoke()
                    return true
                }
            } else if (rk && tt.via == NetRoute.WORKER) {
                routes.onWorkerFailure(tt.providerId)
                workerDead.add(baseProviderId(tt))
            }
            reasons[tt.providerName] = FailReason(tt.providerName, ReasonKind.ERROR, ex.kind)
            failLog.add(clock(), tt.providerName, ex.kind.name, failDetail(tt, ex))
            health.onFailure(tt, ex, clock())
            stats.onFail(tt.key)
            onOutcome?.invoke(tt.key, false, null)
            onStateChanged?.invoke()
            val after = health.blockedUntil(tt, clock())
            if (after != null && after != Long.MAX_VALUE) soonest = min(soonest, after)
            if (ex.kind == ErrorKind.AUTH) emit(RouteEvent.AuthFailed(tt.providerId, ex.httpCode, ex.httpCode == 403 && health.forbiddenCount(tt.providerId) > 1))
            return false
        }

        while (true) {
            if (qi >= queue.size) {
                if (!pass2 && deferred.isNotEmpty()) {
                    pass2 = true
                    consumed.clear()
                    queue.addAll(deferred.values.map { it.viaWorker() })
                } else {
                    break
                }
            }
            val t = queue[qi++]
            if (t.key in consumed) continue
            if (pass2 && baseProviderId(t) in workerDead) continue
            val skipBlocked = !pinned || (ordered.size > 1 && t !== ordered.last())
            if (skipBlocked) {
                val until = health.blockedUntil(t, clock())
                if (until != null) {
                    if (until == Long.MAX_VALUE) {
                        reasons.putIfAbsent(t.providerName, FailReason(t.providerName, ReasonKind.UNAVAILABLE))
                    } else {
                        reasons.putIfAbsent(t.providerName, FailReason(t.providerName, ReasonKind.COOLING))
                        soonest = min(soonest, until)
                    }
                    continue
                }
            }
            if (skipBlocked) {
                val lim = limiter.blockedUntil(t, clock())
                if (lim != null) {
                    reasons.putIfAbsent(t.providerName, FailReason(t.providerName, ReasonKind.USAGE_LIMIT))
                    soonest = min(soonest, lim)
                    continue
                }
            }
            var send = t
            if (t.via == NetRoute.DIRECT) {
                if (t.hasWorker && routes.route(t) == NetRoute.WORKER) {
                    send = t.viaWorker()
                } else if (!routes.directAllowed(t)) {
                    if (t.hasWorker) deferred.putIfAbsent(t.key, t)
                    reasons.putIfAbsent(t.providerName, FailReason(t.providerName, ReasonKind.COOLING))
                    soonest = min(soonest, routes.retryAt(t))
                    continue
                }
            }
            if (req.proactive) {
                val bp = limiter.budgetPressure(t, clock())
                val tag = (if (t.perModelLimits) t.key else t.providerId) + "|" + clock() / DAY_MS
                if (bp >= ALERT_AT && alerted.add(tag)) emit(RouteEvent.NearLimit(t, (bp * 100).toInt()))
            }
            limiter.record(t, clock())
            attempts++
            req.onAttempt?.invoke(send, attempts, ordered.size)
            val msgs = buildMessages(req, t, partial.toString(), toolCut)
            var got = false
            var completed = false
            val tail = ThinkSplit.strip(partial.toString()).takeLast(TAIL_CHARS)
            var holding = tail.isNotEmpty()
            val hold = StringBuilder()
            var began = clock()
            var cur = send
            val qc = StringBuilder()
            var qcOn = !pinned && !qualityRetried && partial.isEmpty() &&
                queue.drop(qi).any {
                    health.blockedUntil(it, clock()) == null && limiter.blockedUntil(it, clock()) == null
                }
            var firstSeen = false

            suspend fun release(text: String) {
                if (text.isEmpty()) return
                if (!got) {
                    got = true
                    val prev = shown
                    shown = cur
                    if (prev == null) emit(RouteEvent.Started(cur))
                    else if (prev != cur) emit(RouteEvent.Switched(cur))
                }
                partial.append(text)
                emit(RouteEvent.Delta(text))
            }

            fun verify(sample: String) {
                val visible = ThinkSplit.strip(sample)
                val why = when {
                    OutputQuality.isPoor(visible) -> "poor output"
                    LangGuard.mismatch(req.lang, visible) -> "language mismatch"
                    else -> null
                }
                if (why != null) {
                    qualityRetried = true
                    throw LlmException(ErrorKind.EMPTY, message = why)
                }
            }

            suspend fun push(text: String) {
                if (text.isEmpty()) return
                if (!firstSeen) {
                    firstSeen = true
                    stats.onFirstToken(cur.key, clock() - began)
                }
                release(text)
                if (qcOn) {
                    qc.append(text)
                    if (qc.length >= QUALITY_CHECK_CHARS) {
                        val parts = ThinkSplit.split(qc.toString())
                        if (!parts.thinking && parts.answer.length >= QUALITY_CHECK_CHARS) {
                            qcOn = false
                            verify(qc.toString())
                        }
                    }
                }
            }

            try {
                coroutineScope {
                    val scope = this
                    fun open(tt: Target, m: List<ChatMsg>): Lane = Lane(
                        tt,
                        transport.stream(tt, m, req.maxTokens, if (tt.model.reasoning) null else req.temperature, req.fast)
                            .map { Chunk(it, null) }
                            .catch { emit(Chunk(null, it)) }
                            .produceIn(scope),
                        clock()
                    )
                    val primary = open(send, msgs)
                    val firstMs = firstTokenMs(t, req.fast && !req.needsVision) + if (req.needsVision) VISION_EXTRA_MS else 0L
                    val idle = idleMs(t)
                    var ch = primary.ch
                    var r0: ChannelResult<Chunk>? = null
                    var waitLeft = firstMs
                    val hedgeAfter = if (!pass2 && !pinned && partial.isEmpty() && hedgeMs > 0 && !t.model.reasoning && (forceHedge || req.firstMessage || hedgeAllowed(t))) hedgeDelay(t, req.firstMessage) else 0L
                    if (hedgeAfter in 1 until firstMs) {
                        r0 = withTimeoutOrNull(hedgeAfter) { ch.receiveCatching() }
                        waitLeft = firstMs - hedgeAfter
                        val cand = if (r0 == null) pickHedge(ordered, t, consumed, !HedgePolicy.restricted(t.model.rpm, t.model.rpd)) else null
                        if (cand != null) {
                            consumed.add(cand.key)
                            limiter.record(cand, clock())
                            var lanes = listOf(primary, open(sendTarget(cand), buildMessages(req, cand, "")))
                            val won = withTimeoutOrNull(waitLeft) {
                                var found: Pair<Lane, ChannelResult<Chunk>>? = null
                                while (found == null && lanes.isNotEmpty()) {
                                    val now = lanes
                                    val (lane, res) = select<Pair<Lane, ChannelResult<Chunk>>> {
                                        now.forEach { l -> l.ch.onReceiveCatching { l to it } }
                                    }
                                    val chunk = res.getOrNull()
                                    val err: Throwable? = if (chunk == null) LlmException(ErrorKind.EMPTY) else chunk.error
                                    if (err != null) {
                                        fail(lane.t, classify(err), false)
                                        lane.ch.cancel()
                                        lanes = lanes.filter { it !== lane }
                                    } else {
                                        found = lane to res
                                    }
                                }
                                found
                            }
                            if (won == null) {
                                for (l in lanes) {
                                    fail(l.t, LlmException(ErrorKind.TIMEOUT, message = "first token timeout"), false)
                                    l.ch.cancel()
                                }
                                return@coroutineScope
                            }
                            for (l in lanes) {
                                if (l !== won.first) {
                                    l.ch.cancel()
                                    hedgeLosses.incrementAndGet()
                                    limiter.refund(l.t, clock())
                                    if (l !== primary) consumed.remove(l.t.key)
                                }
                            }
                            cur = won.first.t
                            ch = won.first.ch
                            began = won.first.opened
                            r0 = won.second
                        }
                    }
                    if (r0 == null) r0 = withTimeoutOrNull(waitLeft) { ch.receiveCatching() }
                    try {
                        var r: ChannelResult<Chunk> = r0 ?: throw LlmException(ErrorKind.TIMEOUT, message = "first token timeout")
                        while (true) {
                            val c = r.getOrNull() ?: break
                            val err = c.error
                            if (err != null) throw err
                            val text = c.text.orEmpty()
                            if (text.isNotEmpty()) {
                                if (holding) {
                                    hold.append(text)
                                    if (hold.length >= HOLD_CHARS) {
                                        holding = false
                                        push(Overlap.strip(tail, hold.toString()))
                                        hold.setLength(0)
                                    }
                                } else {
                                    push(text)
                                }
                            }
                            r = withTimeoutOrNull(idle) { ch.receiveCatching() }
                                ?: throw LlmException(ErrorKind.INTERRUPTED, message = "stream stalled")
                        }
                        if (holding && hold.isNotEmpty()) {
                            val rest = Overlap.strip(tail, hold.toString())
                            if (rest.isNotEmpty()) push(rest) else got = true
                            holding = false
                        }
                        if (qcOn) {
                            qcOn = false
                            if (qc.isNotEmpty()) verify(qc.toString())
                        }
                        if (!got) throw LlmException(ErrorKind.EMPTY)
                        completed = true
                    } finally {
                        ch.cancel()
                    }
                }
            } catch (e: CancellationException) {
                if (!got) limiter.refund(cur, clock())
                throw e
            } catch (e: Throwable) {
                val ex = classify(e)
                val deferredNow = fail(cur, ex, got)
                if (ex.kind == ErrorKind.NETWORK && !got && !deferredNow) limiter.refund(cur, clock())
                if (pinned && !deferredNow) {
                    val moreKeys = queue.drop(qi).isNotEmpty()
                    val switchable = ex.kind == ErrorKind.RATE_LIMIT || ex.kind == ErrorKind.PAYMENT || ex.kind == ErrorKind.AUTH
                    if (!(moreKeys && switchable)) {
                        emit(failure(reasons.values.toList(), soonest, clock(), true))
                        return@flow
                    }
                }
                val trimmed = cutDanglingTool(partial.toString())
                if (trimmed.length < partial.length) {
                    partial.setLength(trimmed.length)
                    toolCut = true
                }
                if (got && (partial.length < config.restartBelowChars || ThinkSplit.strip(partial.toString()).isBlank() || ex.message == "poor output" || ex.message == "language mismatch")) {
                    partial.clear()
                    toolCut = false
                    emit(RouteEvent.Restart)
                }
                continue
            }
            if (completed) {
                if (cur.via == NetRoute.WORKER) routes.onWorkerSuccess(cur.providerId) else routes.onDirectSuccess(cur.providerId)
                health.onSuccess(cur, clock())
                stats.onOk(cur.key)
                onOutcome?.invoke(cur.key, true, stats.latencyMs(cur.key))
                onStateChanged?.invoke()
                emit(RouteEvent.Done(cur))
                return@flow
            }
        }
        val blip = reasons.isNotEmpty() && reasons.values.all {
            it.reason == ReasonKind.COOLING || (it.reason == ReasonKind.ERROR && it.error == ErrorKind.NETWORK)
        }
        if (again && !pinned && partial.isEmpty() && blip) {
            val cleared = health.clearTransient() or routes.clearDirectBad()
            if (cleared || reasons.values.any { it.reason == ReasonKind.ERROR }) {
                delay(config.blipDelayMs)
                emitAll(runOnce(req, false))
                return@flow
            }
        }
        emit(failure(reasons.values.toList(), soonest, clock(), pinned))
    }
}

internal fun failDetail(t: Target, ex: LlmException): String =
    t.model.displayName + (if (ex.httpCode > 0) " HTTP " + ex.httpCode else "") + (ex.message?.takeIf { it.isNotBlank() }?.let { ": " + it.take(70) } ?: "")

internal fun routeKind(ex: LlmException): Boolean =
    ex.kind == ErrorKind.REGION || ((ex.kind == ErrorKind.NETWORK || ex.kind == ErrorKind.TIMEOUT) && ex.connect)

object HedgePolicy {
    const val RPM_CAP = 30
    const val RPD_CAP = 1000

    fun restricted(rpm: Int, rpd: Int): Boolean = (rpm in 1..RPM_CAP) || (rpd in 1..RPD_CAP)
}
