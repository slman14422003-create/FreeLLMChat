---
name: freellmchat
description: Progress log and working notes for the FreeLLMChat Android project (com.freellm.chat). Read before continuing any work on it.
---

# Rules
- Raw code only, no comments in code, no README.md.
- No comments in code; tools/strip-comments.py was used once and removed.
- Keep existing tests passing (Router, Adaptive, UsageLimiter, LocalBrain, FailureLog, LanGuard, PromptVars).
- Every user-visible string goes in values/strings.xml (Arabic) and values-en/strings.xml (English), no duplicate names.
- Every new feature has a settings toggle (SettingsStore) with a beginner-friendly default.
- Verify every import; keep dependencies minimal: OkHttp, kotlinx.serialization and mXparser (math). Add another library only if it is small, on Maven Central, and needs no reflection.
- Do not edit build.yml unless the build needs it.

# Status
- Phases 1 to 5: DONE. Not compiled locally (no Android SDK or Maven access in the sandbox); verified by static review only: imports, string names in both locales, removed APIs.

# Phase 1 map
- domain/TokenBudget.kt: TokenEstimator, MaxTokensPlanner (dynamic max_tokens), RequestFitter (fits, clampLast).
- domain/ContextPlanner.kt: split recent/older, digest fallback, summary prompt, update thresholds.
- domain/AnswerCache.kt: CacheKey (SHA-256 of normalized question + short context), CachePolicy (TTL).
- domain/DocChunker.kt: chunk and keyword-ranked selection for long attachments.
- domain/SideTasks.kt: LightPicker and SideTasks (summaries and other side jobs go to the lightest healthy model).
- domain/Concepts.kt: synonym groups used by LocalBrain.tokens for meaning-level matching.
- domain/UsageLimiter.kt: pressure() and budgetPressure().
- domain/Router.kt: order() demotes models that cannot fit the estimate or are above 90% pressure; emits RouteEvent.NearLimit at 80% of a daily or monthly budget.
- data/db: Room v4 (conversations.summary, summarizedUpTo, table answer_cache, MIGRATION_3_4).
- data/SettingsStore.kt: contextSummary, answerCache, cacheTtlHours, dynamicTokens, smartAttachments, budgetAlerts.
- ui/ChatViewModel.kt: cache lookup before any network call, windowed history plus summary line, dynamic max tokens, request clamp, background summary update, compact system prompts.
- ui/OtherScreens.kt: six new settings rows.
- Tests added: TokenBudgetTest, ContextPlannerTest, AnswerCacheTest, DocChunkerTest, LocalBrainConceptTest, BudgetRoutingTest.

# Phase 2 map
- domain/Compare.kt: CompareRequest/Result/Side, Comparer (parallel, pinned), CompareChoice, Merger.
- domain/SideTasks.kt: StrongPicker, picker and temperature params.
- ui/CompareScreen.kt, ModelSheet (PickPurpose.COMPARE), ChatViewModel compare/choose/merge. Key: compare_merge.

# Phase 3 map
- domain/Search.kt: SearchResult, SearchProvider, HtmlText, SearchParsers, SearchCacheKey, Excerpt, UrlPolicy, SourcesPrompt, SearchLimits, SearchQuota, SearchPolicy.
- domain/WebSearch.kt: QueryBuilder, WebSearchPipeline.
- data/SearchClients.kt (Google PSE, Brave, Tavily, Serper), data/PageFetcher.kt (SSRF-safe).
- Room v5 (messages.sources, table search_cache, MIGRATION_4_5). ui/SearchScreens.kt wizard. Key: web_search.

# Phase 4 map
- domain/AnswerPolicy.kt: SourceRank, AnswerPolicy, TemperaturePolicy, Verifier. Keys: answer_temperature, verify_answers (default off).
- Temperature flows ChatTransport.stream (default overload), OpenAiClient.body, RouteRequest.

# Phase 5 map
- domain/Errors.kt resource-based labels; ui/ErrorText.kt; Router emits structured FailReason, no hard-coded text.
- Theme.kt tokens Motion, Spacing, Corners applied across ui.
- ModelBadge and switched_notice in ChatScreen; try-other button on every error.
- OtherScreens: collapsible advanced settings; mode_adaptive is the smart auto default.
- data/ShareCard.kt (CardText, ShareCard): reply as PNG card via CreateDocument then share intent.

# Local search
- data/WebViewSearch.kt (hidden WebView, engines google then ddg then bing, EngineHealth cooldown, wipes cookies/cache/history after every search), data/LocalSearchParse.kt (EXTRACT_JS, unwrap, parse), domain ChainSearch (key first, local as backup). Key: local_search.
- EXTRACT_JS must stay balanced: LocalSearchParseTest.extractScriptIsBalanced guards it.

# Round 3
- OpenAiClient auto-continues up to 2 times when finish_reason is length (internal parseChunk is tested in OpenAiParseTest).
- worker.js has a /fetch?url= route (https only, private hosts refused, 700KB cap); PageFetcher tries it first when a proxy URL is set, then direct.
- Local search engines: google, ddg, bing, yahoo (NAMES parallel to engines()).
- Search settings has a Worker check button hitting <proxy>/_debug.
- Not done on purpose: new search provider, QR provider export, LaTeX/Mermaid rendering, MCP.

# Next
- Run `./gradlew testDebugUnitTest` once and fix any compile error first.
- Then a manual pass on device: compare dialog on phone and tablet, search wizard per provider, share card with RTL text.

## Round 4
- ProviderErrors.kt: maps HTTP/stream errors to ErrorKind; POLICY (OpenRouter free-model data policy) disables the provider until settings change; daily 429 waits until UTC midnight; "No endpoints found" is SERVER (transient).
- OpenAiClient: reasoning models get max_tokens >= 3000.
- ImagePreview.kt: tap a sent image to open a zoomable dialog (AttachThumb onClick).
- CodeFiles.kt + ZipExport.kt: file blocks in a reply (label line "File: path", info string, or first-line comment) are extracted; message menu "save as ZIP" appears only when files are found; CodeFiles.SYSTEM is appended to the system prompt.
- Tests: CodeFilesTest, ZipExportTest, SpeechTextTest, ProviderErrorsTest.

## Round 5 (tools + Whisper voice)
- Tools (domain/Tools.kt): prompt-based protocol that works with every provider. The model writes <tool_call>{json}</tool_call> or the body form <tool_call name="project_write" path="x.py">code</tool_call>; ToolRunner wraps router.stream, runs the tools, appends assistant call + <tool_result> user message and streams the next round (max 6 rounds, 8 calls per round). Raw tool markup is never shown (ToolProtocol.visibleLength withholds partial tags and dangling code fences).
- ToolPolicy.select picks tools by keywords (smart) or all enabled (always); no tools means zero overhead. Tool turns are not cached and not learned by the local brain.
- Executors live in data/ToolHost.kt: calculator (MathEngine, mXparser, 5 s timeout), convert (UnitConvert + open.er-api.com currencies), datetime (DateTools, Hijri), web_search (same provider/quota as chat search), fetch_url, wikipedia, run_js (hidden WebView, no network, JsRunner), run_code (optional Piston-compatible URL), check_syntax (json/xml/js), project_* (Workspace in filesDir/workspaces/<conversationId>, ProjectTemplates, exported through the existing ZIP menu when the message note starts with the folder emoji).
- Tool steps are stored as note lines starting with the wrench emoji (no DB migration) and shown by ToolTrace.
- Settings: Settings > Tools (master, smart/always, per-tool, runner URL, workspace) and Settings > Voice.
- Tests: ToolsTest (protocol, policy, templates, ToolRunner), VoiceTest (VAD, WAV, splitter, units, dates).
- Not compiled locally (no Android SDK or Maven): run `./gradlew testDebugUnitTest` and fix compile errors first. Riskiest spots: mXparser API in MathEngine, WebView bridge in JsRunner.

## Round 6 (robustness)
- Router: hedged start. If a non-reasoning model has no first token after the hedge delay (1.8 s for the first message, otherwise 60 percent of the model's p95 or twice its mean latency, clamped to 1.2 to 2.5 s), the next eligible model (different provider preferred) starts in parallel; the first lane that answers wins, the other is cancelled. Toggle: Settings > fast switching (Router.hedgeMs). Reasoning models get a longer first-token and idle window (RouterConfig.reasoningFactor).
- Health: TIMEOUT and INTERRUPTED count double toward a cooldown; Health.clearTransient() reopens models cooled by generic failures. A network blip (all models cooling or NETWORK errors) triggers one automatic retry after 1 s; network callback in FreeLlmApp clears the OkHttp pool and transient cooldowns when the connection returns.
- OpenAiClient: when a target has two bases (worker proxy + direct) the first gets a 10 s response-header budget (30 s reasoning) before the second is tried; a base that timed out or failed to connect is tried last for 2 minutes (orderedBases).
- OkHttp pool keeps idle connections 20 s (stale sockets after Wi-Fi/mobile switches were a hang source).
- cloudflare-worker: request body is buffered so one automatic retry on network errors and 502/503/504/52x is possible; 25 s header timeout inside a 40 s budget; /_ping endpoint; x-worker-ms header; 30 MB request cap.
- CrashLog: last fatal or handled coroutine exception saved to files/last_crash.txt, shown in Settings with a share button; every viewModelScope launch and appScope use CrashLog.guard. Room falls back to destructive migration only on downgrade.
- Tests: RouterHedgeTest (race, failure, reasoning window, blip retry, health).

## Round 7 (continuity, voice terms, switch speed)
- ChatViewModel.generate: short follow-ups (<= 80 chars in a chat with history) are classified together with the previous user message, skip the local brain (local-first, fallback, past-answer memory) and the ambiguity LLM call; TokenSaver never uses QUICK compaction in a chat with history; CONTINUITY_PROMPT is added to the system prompt once the chat has more than one message so a newly selected or fallback model continues the same conversation.
- ContextPlanner.KEEP_RECENT 8 -> 14, digest 1100 chars / 160 per message.
- Speed: FreeLlmApp builds RouterConfig with first token 10 s, idle 15 s, hedgeMs 3 s (RouterConfig class defaults are 10 s, 20 s and 0); worker TTFB 7 s; one TIMEOUT or INTERRUPTED now cools a model down (weight 3); latency bucket is used for every adaptive request.
- Test added: GroqTermsTest.
- Not compiled locally: run `./gradlew testDebugUnitTest` first.

## Round 8 (multi-key, camera)
- Keys: up to MAX_KEYS (8) per provider, stored newline-joined in SecretStore key_<id>. ProviderManager.keysOf / removeKeyAt; testAndSave now tests only new keys and merges with saved ones. Targets for extra keys use providerId "<id>#<n>".
- Router: groupKeys keeps all keys of the same provider+model adjacent right after the first one, so a limited key hands over to the next key before any other provider; pinned models match by baseKey (provider/model without #n) and move to the next key on RATE_LIMIT, PAYMENT or AUTH; pickHedge prefers another provider (baseProviderId).
- ChatViewModel: AuthFailed with several keys shows key_rejected_notice and does not disable the provider.
- ProviderScreens: saved keys list (masked) with per-key delete, add-another-key field.
- Camera: ui/CameraCapture.kt (CameraX 1.3.4: core, camera2, lifecycle, view), multi-shot, per-photo select/deselect/delete, flash, flip; ChatScreen attach menu item "Camera" asks CAMERA permission then vm.attachImages(uris). Manifest: CAMERA + optional camera features. Attachments fallback path (API < 28) applies EXIF rotation.
- Tests: RouterKeysTest.
- Not compiled locally: run `./gradlew testDebugUnitTest assembleDebug` first.

# Phase 6 map
- ui/Markdown.kt: FileCard composable (title present → card, else CodeBlock). codeColors() and fileFormat() extracted as top-level. FileCard: 2-dp primary accent bar, filename in monospace, format badge from extension, copy icon, expand/collapse chevron, auto-collapsed when > 30 lines.
- domain/Think.kt: ThinkSplit (split, strip, steps). ThinkParts data class.
- ui/ThinkPanel.kt: ThinkChip (chip + ModalBottomSheet timeline). Steps shown on dotted vertical line.
- data/OpenAiClient.kt: streams <think>…</think> around reasoning_content/reasoning delta fields.
- domain/CodeFiles.kt: ZIP_SYSTEM prompt, zipCommand(), stripCommand(), wantsZip(), fileLabel(). ZIP_SYSTEM injected when user asks for zip.
- ui/CameraCapture.kt: BoxWithConstraints, landscape/portrait split, safeDrawing insets, adaptive shutter/thumb size.
- Tests: ThinkSplitTest (think split, zip command, wantsZip, extract-ignores-thinking).

## Round 9 (audit: security, speed, logic, dead code)
- Router: a hedge lane that loses the race is released again (consumed.remove) so it can still serve as fallback; think markup is stripped before a partial answer is handed to the next model (Router.buildMessages, tail, restart check) and in OpenAiClient auto-continue.
- ChatViewModel: start() cancels and joins the previous job; only a reply that reached RouteEvent.Done is cached or learned by the local brain (stopped partial answers no longer poison them); brain work in finally runs on Dispatchers.Default; search budget 40 s -> 20 s; CodeFiles.SYSTEM only for code or project requests; delete-all in settings goes through deleteAllChats (workspace and attachments cleaned).
- Attachments: sweep() removes files no message references (after delete conversation/message, delete all, VM init); copy limit 60 MB, docx xml limit 12 MB.
- ProviderManager: single Built holder for the targets cache, testAll runs providers in parallel (checkProvider).
- CatalogGuard (CatalogRepository.kt): a remote or cached catalog cannot move a bundled provider to another host and new providers need https (or LAN).
- worker.js: /fetch follows redirects manually and re-checks every hop; only GET and POST accepted. Set the SECRET variable and put it in the proxy URL path to close the open proxy.
- WebViewSearch only navigates to https. SecretStore.importAll(replace) keeps device-local x_ keys. BackupManager.apply tolerates malformed files. BrainStore.save is serialized by a Mutex. OkHttp pool 10 idle connections / 30 s.
- Removed: unused strings (16), unused imports, ProviderManager.move, BrainStore.exportJson, ChatViewModel.clearBrain.
- Tests added: CatalogGuardTest, RouterHedgeTest (losingHedgeLaneStaysAvailableForFallback, continuationDoesNotCarryThinkMarkup).
- Open decision: app/keystore/freellm-release.jks and its password are committed in build.gradle.kts. Rotating them breaks update-over-install, so it was left unchanged.
- Not compiled locally (no Android SDK): run `./gradlew testDebugUnitTest assembleDebug` first.

## Round 10 (security, correctness, stability, polish)
- Signing: build.gradle.kts reads KEYSTORE_FILE, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD only; without them it signs with the debug keystore. The committed release.jks and its .gitignore exception are removed; build.yml unchanged (its secrets flow already exports those variables).
- Proxy: no BuildConfig.DEFAULT_PROXY fallback; SettingsStore.proxyUrl is "" when unset and an empty value means direct connections. Settings row can set or clear it, with a one-time notice that a proxy sees keys and prompts. Routing logic lives in data/ProxyRouting.kt.
- Tools: ToolProtocol.system declares <tool_result> and <untrusted> content as data; fetched and search text is wrapped in <untrusted>. domain/FetchGuard (ChainState per round chain): rejects long queries and copied conversation text, asks for confirmation on hosts not in the user message or previous search results, blocks re-fetching a host after project_write or run_js. toolsMode default is smart; always mode keeps project tools behind projectIntent.
- Network: cleartext off by default; domain-config permits localhost, 127.0.0.1, 10.0.2.2, .local, .lan, .home.arpa. LanGuard stays the enforcing interceptor, allows 100.64.0.0/10 and a runtime user-host list (LanGuard.registerUrl). Android cannot extend network_security_config at runtime, so plain-http LAN hosts given as raw IPs still need https or a .local/.lan name.
- Vision: needsVision comes from the last user message only; older images are kept only if every candidate supports vision, otherwise replaced by a text placeholder (HistoryImages).
- LocalBrain and cache: BrainEntry.expiresAt (30 days), BrainPolicy (follow-ups and context-dependent questions are neither learned nor served), local-first confidence 0.95 (Tuning.LOCAL_CONFIDENT) with number and quoted-token check, unified time sensitivity (QuestionClassifier.needsFresh with any 20xx year at or after the current one), CacheKey includes style, instructions, language, no cache or learning when needsFresh or the answer is poor.
- Errors: streamKind uses word-boundary rate-limit matching; 403 is AUTH only when the body says invalid key, unauthorized or permission, otherwise SERVER; 403 never calls markFailed, repeated 403 cools the provider for 10 minutes with a notice.
- UsageLimiter: UTC day by default, optional resetTz on providers in models.json (gemini uses America/Los_Angeles), refund() for NETWORK failures before a response, cancellations and losing hedge lanes.
- Router: hedging skipped for providers with rpm <= 30 or rpd <= 1000 unless the user switches fast switch on explicitly; primary that lost a hedge race is no longer marked failed; first token and idle timeouts scaled from measured latency inside the RouterConfig floors and ceilings; TIMEOUT counts once toward cooldown after a success in the last 10 minutes.
- Projects: CodeFiles.wantsProject needs build verb + project noun + code word or explicit zip/project/files word; the bare compress/pressure word is gone from zip detection.
- AutoBackup: failed export deletes the created document, no autoBackupLast update, one hour back-off, empty files are not counted in KEEP. Auto-resume is skipped for NO_PROVIDER, NO_VISION, PINNED_MISSING, AUTH, POLICY (ResumePolicy).
- Attachments: data/TextImport accepts known text types, strict UTF-8 then windows-1256 then ISO-8859-1, extracts xlsx and pptx text, decodes numeric entities in docx, rejects everything else with attach_unsupported. Sweep keeps files younger than 10 minutes.
- Chat UI: auto-scroll only while near the bottom, jump-to-bottom button, vm.send returns Boolean and the input clears only when accepted, send disabled while importing, delete cancels and joins the running job, search debounced 300 ms with escaped LIKE and LIMIT 100. Draft moved into SecretStore.
- Polish: SecretStore reset flag with dialog and restore shortcut; backup can include conversations and optional attachments with an explicit list in BackupUi, Preview.providers counts key_ entries only; models.json remote update needs a matching models.json.sha256 (catalog.yml writes it); AppRoot is not composed while locked, FLAG_SECURE while appLock is on, explicit disable flow when no biometrics or screen lock exists; UI language defaults to device Arabic or English else English; local search warning and 3 s consent/captcha fail-fast; JsRunner runs once, XML check rejects DOCTYPE and entities; worker.js requires SECRET, unused upstreams removed.
- Tests: RouterRound10Test, ProviderErrorsRound10Test, LocalBrainRound10Test, AnswerCacheRound10Test, CodeFilesRound10Test, ToolGuardRound10Test, AutoBackupRound10Test, LanGuardRound10Test, UsageLimiterRound10Test, AttachmentsTypeFilterTest, Round10Test (data), Round10DomainTest.
- Open decision: keystore rotation. The old release keystore password was public in git history, so it must be treated as compromised; rotating breaks update-over-install for existing users and was not done here. Decide whether to publish under a new key or keep the old one for continuity.
- Not compiled locally (no Android SDK or Gradle): run `./gradlew testDebugUnitTest assembleDebug` first.

## Round 11 (voice reliability, routing speed, diagnostics)
- Voice fast path (ChatViewModel.generate with voiceMode): no web search, tools, ambiguity step, summary digest or brain context; mode FAST, fast flag on the request, max tokens 320, last 8 messages, VOICE_PROMPT kept.
- Stats and health persistence: ModelStats and Health export/import through Router.snapshot/restore into UsagePrefs key router_state_v1 (saved 3 s after the last change). Counts and samples decay with a 3-day half-life, entries older than 14 days are dropped, cooldowns persist with their expiry. Seed latency comes from tools/health.json, copied into assets by the copyHealthSeed Gradle task (HealthSeed.parse, ModelStats.seed, only when there is no history).
- Router.order: rating and latency bucket count before priority only for models with at least 5 samples (RouterConfig.minSamples); below that they are tie-breakers after priority. Fast requests (QUICK, EASY, voice) demote reasoning models.
- Timeouts: first-token and idle timeouts come from each model's p95 (last 20 samples, needs 5) inside floors and ceilings in RouterConfig; without history the FreeLlmApp config (first token 10 s, idle 15 s, doubled for reasoning) stays. Fast requests use 6 to 8 s and the transport no longer forces the 3000 token minimum for reasoning models (1024 instead, ChatTransport.stream with fast flag).
- Hedging: restricted models (rpm 30 or less, rpd 1000 or less) may hedge on fast requests while pressure is at most 50 percent; the second lane must be on a different provider and under 80 percent pressure; the loser is cancelled and refunded as before.
- Quality and language checks run before anything is shown: replies under 200 characters are buffered, a poor reply (OutputQuality) or a language mismatch (LangGuard) moves to the next model without Restart flicker; the second model's reply is accepted. Buffered text is flushed on a mid-stream error so continuation still works.
- Failure handling: auto-resume delay 2 s (times attempt) instead of 15 s, blip retry 400 ms. First trip of a model that never succeeded cools for at most 20 s. Health.onNetworkChange (network available and VPN transport change) clears transient cooldowns and caps backoff at 1. Provider cooldown stays per key (providerId with #n) or per model (perModelLimits).
- Pre-flight: AmbiguityResolver.heuristic replaces the LLM call; one SettingsStore.snapshot() (GenSettings) per generate; tool protocol only when ToolPolicy.hasIntent; optional parallel assist search (SearchPolicy.shouldAssist, factual questions, more than half of the search quota left) whose sources are attached after the answer; SideTasks default picker SidePicker keeps the top 2 models and anything above 50 percent pressure for chat (applies with more than 4 candidates); summaries wait 6 s and until the chat is idle.
- Warm-up: ProviderManager.warmUp opens connections to the top 3 providers when a chat opens and when the app returns to the foreground (60 s throttle).
- Language guard: LangGuard.detect adds "Reply in <language>" to the system prompt for Arabic and English messages, translation requests are exempt, the cache key uses the message language, greetings and language-mismatched replies are neither cached nor learned.
- Token estimate: ContextTrimmer.estimate uses 2.2 characters per token for Arabic script and 3.5 for the rest.
- Catalog: CatalogRepository sends If-None-Match with the stored ETag (304 keeps the cache), CatalogGuard.prune removes models past expiresAt on load and on refresh.
- Diagnostics: TimingLog keeps the last 50 requests (classify, prep, search, first token, switches, final model, total), Diagnostics screen and Model Health screen (latency, cooldown remaining, success rate) are reachable from Settings.
- Markdown: MarkdownText already re-parses only the unstable tail (stableSplit), left unchanged.
- Tests: Round11Test (domain) and Round11DataTest (data) cover proxy-to-direct fallback, stats persistence and decay, ordering with few samples, hedge refund, quality check before emit, language guard, session closing reason, ghost filter by duration, cooldown policy, snapshot restore, estimates, splitter and VAD. RouterTest.poorOutputRetriesOnNextModel now expects no Restart; the resolver test uses the local heuristic.
- Not compiled locally (no Android SDK or Gradle): run `./gradlew testDebugUnitTest assembleDebug` first.

## Round 12 (direct first, worker as fallback, connection layer, speed)
- Routing: baseUrl is always the direct URL and altBaseUrl the worker URL (blank without a proxy). ProxyRouting.baseFor returns direct first, worker second. Target has `via` (NetRoute DIRECT or WORKER), `hasWorker`, `activeBase`, `viaWorker()`; `key` is unchanged.
- Errors: ErrorKind.REGION (451, or 400/403 with region phrases or a Cloudflare HTML block) with err_label_region and err_msg_region in both string files; LlmException has `connect` (set when call.execute() failed or the headers watchdog fired, never for stream-read cuts; "vpn required" is NETWORK with connect false). Health ignores REGION; ResumePolicy skips it.
- RouteState (domain/RouteState.kt): per provider (id before '#') direct-bad window (90 s, 900 s for REGION), worker-good window (30 min), route(), retryAt(), clearDirectBad(), reset(), snapshot(). Router owns `routes`, resets it on network change, exposes `routed()` and `report()` for side callers.
- Router.runOnce: queue with index loop; a direct connect-level or region failure on a target with a worker is not counted against the model (no health, stats, outcome, AuthFailed; limiter refunded) and the target is deferred. After the queue is exhausted the deferred targets are appended once as worker copies (pass 2, no hedging); a worker connect failure marks the provider in workerDead and skips its remaining models. Rate limits, router-level first-token timeouts and mid-stream failures are never deferred. Pinned mode defers once then fails. Blip retry also clears direct-bad state.
- OpenAiClient: single attempt on activeBase, no base ordering; x-freellm-ttfb only on the worker route; warm() pings the worker root or HEAD on the direct host by route; test() tries direct then worker and retries on REGION too; HTTP/1.1 client used for 10 minutes per provider after a headers timeout while a VPN is active.
- SideTasks: uses router.routed(), retries once through the worker on route-level failures when a proxy exists, and reports every outcome to the router. PageFetcher and HttpSearch go direct first and use the worker only after an unreachable result (IO failure, timeout, 403, 451).
- Connection layer: NetState (default network callback, VPN and validated flags, bound SocketFactory), VpnGuard (vpn_only mode blocks non-LAN requests while no VPN is active), NetDns (network-bound lookup, IPv4 first, 5 min cache without caching failures, DNS-over-HTTPS fallback for public dotted hosts only, injectable resolvers for tests). FreeLlmApp: 5 s connect timeout, 25 s ping interval, dispatcher 64 and 10 per host, pool 16, foreground warm-up every 4 minutes, warmUp(force). okhttp-dnsoverhttps added at the okhttp version.
- Settings: net_path (auto or vpn_only, included in backups) with a Connection path row and dialog; Diagnostics shows a Network section (path, validated, setting, one line per route).
- Speed: ProviderManager.warmUp takes the top 3 providers (with samples first) and warms the routed target; latencyBucket thresholds 700, 1500, 3000, 6000 ms (2 without samples); hedgeDelay is 60 percent of p95 (or twice the mean) inside the existing bounds; the search query rewrite is skipped for short assist searches (under 12 words, no attachment, no search intent) via QueryBuilder.skipRewrite, mandatory searches are unchanged.
- Tests: RouteStateTest, RouterDirectFirstTest, HealthClearProviderTest, SideTasksRouteTest, NetDnsTest, OpenAiClientRouteTest, plus additions to ProviderErrorsTest, ProxyRoutingTest, AdaptiveTest, RouterHedgeTest, Round11Test and SearchClientsTest.
- Not compiled locally (no Android SDK or Gradle): run `./gradlew testDebugUnitTest assembleDebug` first.

- Test fix: RouterHedgeTest.hedgeDelayFollowsP95WithHistory seeded p95 2500 gave hedge delay 1500 ms, equal to the primary's 1500 ms answer (a virtual-time tie that opened a hedge); the seed is now 3000 ms (delay 1800 ms). Keep seeded p95 times 0.6 clear of any fake-transport delay.

## Round 12 follow-up (cut answers, false empty replies)
- Router quality check: the 200-char sample now waits for the think block to close and counts only visible answer chars, so reasoning models are no longer rejected as an empty reply while thinking.
- OpenAiClient: a stream that ends without finish_reason or [DONE] is now INTERRUPTED even when text arrived (router continues on the next model); stream-cut errors carry the exception class and message, and under a VPN the provider moves to HTTP/1.1 for 10 minutes.
- Overlap.strip ignores whitespace and markdown marks; Router HOLD_CHARS 160 and TAIL_CHARS 200 so a restarted line from the next model is deduplicated.
- FailureLog entries have an optional detail field (model, HTTP code, message) shown under each row of the failure log.
- Tests: AdaptiveTest.overlapIgnoresMarkdownAndLongRestarts, RouterHedgeTest.longThinkingIsNotMistakenForEmptyReply. Not compiled locally: run ./gradlew testDebugUnitTest.

## Round 13 (local Whisper, compact image status)
- Image wait text: ui/chat/MessageItem.kt StreamItem, when s.status != null the status row is compact (9 sp text at 55 percent alpha, 11 dp star, 9 dp progress ring, 8 sp percent, no typing dots). Without a status the old layout stays.
- Native: app/src/main/cpp/CMakeLists.txt fetches whisper.cpp v1.7.5 with FetchContent (needs network and git at build time) or uses -PWHISPER_CPP_DIR=<local checkout> for offline builds; whisper_jni.cpp exposes initContext, freeContext, transcribe (returns UTF-8 bytes, decoded in Kotlin because segment text can end mid character). build.gradle.kts: externalNativeBuild cmake 3.22.1, abiFilters arm64-v8a only, c++_static, flexible page sizes. proguard keeps WhisperNative and native methods.
- data/dictation: WhisperNative (lazy loadLibrary, available()), WhisperRuntime (one cached context, mutex, released after 90 s idle, decode), WhisperDictation (DictationEngine: AudioRecord 16 kHz, Vad segments, sequential transcription, partial per segment, final on stop or after 2.5 s silence, 8 s without speech gives ERROR_SPEECH_TIMEOUT), WhisperModels (files/whisper, resumable download with Range, HEAD without redirects reads X-Linked-Etag/X-Linked-Size from Hugging Face for sha256 and size check, import custom ggml .bin by magic bytes, progress and result flows, download runs in appScope so it survives leaving the screen), ModelStore (new quantized levels FAST_Q, BALANCED_Q, ACCURATE_Q, MOST_ACCURATE_Q, TURBO_Q, pageUrl, parseLinkedEtag, isGgml, pick, DEFAULT ACCURATE_Q, CUSTOM).
- Voice mode values in SettingsStore.voiceInput: system, offline, auto (VoiceInputMode.parse). SettingsStore.whisperModel holds the ModelLevel name or CUSTOM. ui/chat/Dictation.kt holds both engines and picks through DictationManager at each start; offline needs an installed model, otherwise it falls back to the system engine.
- ui/WhisperScreens.kt (route whisper, opened from Settings > Voice input): per-model size, full download URL, open-link button, download, cancel, delete, radio select, RAM warning, custom import. Strings whisper_* and voice_mode_offline/auto in both locales.
- Tests: WhisperModelsTest.
- Not compiled locally (no Android SDK, NDK, Gradle or network): run ./gradlew testDebugUnitTest assembleDebug first. Riskiest spots: CMake option names of whisper.cpp v1.7.5 (GGML_* flags), whisper_full_params fields, FetchContent in CI.
- Open: only arm64-v8a is built; add armeabi-v7a or x86_64 to abiFilters if needed. values-en lacks some diag_* and health_* strings that exist in values (older gap).

## Round 14 (complete project and file generation, save card)
- Root causes found: MaxTokensPlanner capped every reply at 6000 tokens (3000 for code) and a finish_reason=length reply was treated as finished after 2 auto-continues; ToolProtocol.parse executed a project_write block that had no closing tag with the cut body; the ZIP button depended on the model printing [[EXPORT_ZIP]]; tool mode allowed only 6 rounds and 8 calls and kept every file body in the history; nothing verified that referenced resources, classes or files existed.
- domain/ProjectCheck.kt: planned() and stripPlan() for the [[PLAN: ...]] line, issues() (cut files by bracket/string scanner and XmlCheck, placeholder lines, empty files, planned but missing files, Android Gradle structure, namespace, gradle.properties, proguard file, manifest classes, @resource and R.x references, dependencies for imports, Compose plugin, web links, node requires and package.json, python requirements), review() for a reply, fixPrompt() and summary().
- domain/CodeFiles.kt: SYSTEM, ZIP_SYSTEM, ANDROID_RULES, WEB_RULES, REPAIR_CONTINUE, stackRules(), extractFinal() and extractReport(markdown, overwrite) (a rewritten file replaces the earlier block instead of getting a -2 suffix), stripCommand also hides the plan line.
- domain/TokenBudget.kt: MaxTokensPlanner.project(maxWindow) up to 24000. ModelDef.maxOutput (optional in models.json). OpenAiClient: clampTokens (context window and maxOutput), one or two retries with a smaller max_tokens when a 400 names the limit (learned per model), 8 auto-continues for big replies and INTERRUPTED instead of a silent end when still cut (the router then continues on the next model).
- domain/Tools.kt: unclosed project_write/run_js body that fails the cut check goes to ParsedCalls.cut and is answered with a rewrite request, never saved. Project mode (ToolContext.projectMode): 30 rounds, 12 calls per round, no intermediate text, earlier project_write bodies are replaced by a stub (compactWrites), project_plan tool (ChainState.plan), and a completion gate (ProjectCheck.issues on the workspace, up to 3 times) before Done. ToolHost.project_write reports the files still to write.
- ChatViewModel: bigOutput (project mode or project/zip ask) uses MaxTokensPlanner.project; ZIP_SYSTEM and stack rules are added for every project ask, not only the word zip; autoComplete() (setting projectAutoFix, default on) re-asks for missing or cut files up to 2 times through generate(cont, repair); repairProject() for the card button; saveFile().
- ui/chat/ProjectCard.kt replaces the ZIP button: file name, count and size, check result, list of problems, save ZIP or save single file, show files, complete-the-missing-parts button. The automatic save dialog after a reply was removed.
- ProjectTemplates: android-compose fixed (namespace and applicationId from the name, icon, proguard file, colors, gradle.properties, GitHub workflow), new android-views template. Settings > Tools has the Complete projects automatically switch.
- Tests: ProjectCheckTest (every template must be issue-free, cut files, plans, Android and web checks, cut tool block, token budget, compactWrites).
- Not compiled locally (no Android SDK or Kotlin compiler): run ./gradlew testDebugUnitTest assembleDebug first. Riskiest spots: ProjectCheck scanner and regexes, the ToolRunner quiet mode, ProjectCard imports.

## Round 14 follow-up (stub leak)
- Bug: compactWrites replaced old project_write bodies by a [saved] stub inside the tool_call, models copied it and wrote files whose whole content was "[saved]". Now the whole block becomes the plain line "Wrote path (N chars).", ToolHost.write rejects marker-only content (ProjectCheck.isStub), ProjectCheck flags stub and near-empty files, MAX_GATES is 5, and the project prompt says never to write such markers as content.

## Round 15 (ProjectFixer, professional project output)
- domain/ProjectFixer.kt: deterministic repair of boilerplate that models often skip or stub, applied before checks, at export and in the tool-mode gate. Android: settings.gradle(.kts) with pluginManagement/dependencyResolutionManagement and include, removal of misplaced pluginManagement blocks from build files, root build.gradle(.kts) with plugin versions (Compose plugin for Kotlin 2), namespace in the app module, gradle.properties (useAndroidX), proguard-rules.pro, .gitignore, GitHub Actions build workflow, manifest regeneration when it is a stub (launcher activity found from sources), INTERNET permission when network classes are used, undeclared activities, default @color/@string/@dimen/@style values, adaptive launcher icon with foreground and round variant. Node: package.json with main, start script and dependencies. Python: requirements.txt. Layouts, logic and classes are never invented; they stay issues for the model.
- ProjectCheck.review(markdown, fix = true) returns the fixed files and ProjectReview.added; missingResources() and nodeDeps()/pyDeps() are shared by checker and fixer. ToolContext.projectPut writes fixes back to the workspace; ChatViewModel.saveZip exports ProjectFixer.fix(files). ProjectCard shows how many standard files were added.
- Tests: ProjectFixerTest (stubbed skeleton becomes issue-free, default resources, manifest additions, node/python deps, templates untouched).

## Prompt batch 01 (accuracy core)
- data/SettingsStore.kt: brainLocalFirst and brainContext default to false; new setting brain_learn_mode (rated or auto, default rated) as brainLearnMode in GenSettings, flow and setBrainLearnMode. ui/OtherScreens.kt has the row and ChoiceDialog (key brainlearnmode).
- domain/IntentMatch.kt: negation, number, Jaccard and length checks; LocalBrain.bestStrict also requires IntentMatch.same. Test: IntentMatchTest.
- ChatViewModel: LOCAL_CONFIDENT 0.95; auto-learning only when brainLearnMode is auto (thumbs-up in rate() always learns); answer cache skipped for HARD, REASON and CODE; forgetAnswerFor() on regenerate and forgetQuestion plus cacheForget on edit; accuracy-focused SYSTEM_PROMPT.
- data/OpenAiClient.kt body(): no temperature field for reasoning models.
- Not compiled locally (no Kotlin or Android SDK in the sandbox). Run ./gradlew testDebugUnitTest first.

## Prompt batch 02 (verify and summary)
- Setting verify_factual (verifyFactual, default false) with a ToggleRow next to verifyAnswers. domain/AnswerPolicy.kt Verifier: SYSTEM_PLAIN, promptPlain, shouldVerifyPlain, runPlain. ChatViewModel runs it after the sourced verification block and writes the warning into the message notes.
- domain/ContextPlanner.kt: keyFacts() and a Keys line appended by digest(); the Keys line is carved out of maxChars so the digest never exceeds its limit; default 1400 chars and 220 chars per message; SUMMARY_SYSTEM keeps names, numbers, decisions and identifiers exactly.
- Tests: VerifierPlainTest, ContextPlannerTest.keyFactsKeepIdentifiersUrlsAndNumbers.

## Prompt batch 03 (security and backup)
- data/SecretStore.kt create(): two open attempts, then reset_pending, copy of the corrupt prefs file to secrets_v1.corrupt.xml, deletion of the master key, reopen.
- data/BackupManager.kt export(..., includeKeys = true): empty secrets object when false. AutoBackup keeps the default.
- ui/BackupUi.kt export dialog: include-keys switch, keys warning, password minimum 8 with a short-password message.
- app/build.gradle.kts: release tasks warn when MODELS_URL still has OWNER/REPO, and fail when REQUIRE_RELEASE_SIGNING is 1.
- BackupKeysTest skipped: BackupManager needs Android Context and no JVM fake exists.
- Not compiled locally. Next: 04-coherence-refactor.md.

## Tuning and policy
- domain/Tuning.kt holds shared thresholds: LOCAL_CONFIDENT, LOCAL_FALLBACK, FOLLOW_UP_CHARS, KEEP_RECENT, SEARCH_BUDGET_MS, LATE_SEARCH_MS, QUICK_MAX_TOKENS. ChatViewModel, BrainPolicy and ContextPlanner read them from there.
- domain/MemoryPolicy.kt decides cache store, cache lookup, local brain and recall in one place (MemoryInput to MemoryDecision); test: MemoryPolicyTest.
- domain/IntentMatch.kt guards local answers (negation, numbers, token overlap, length).
- ChatViewModel.generate delegates to tryMemoryAnswer, fallbackToBrain and rememberAnswer.

## Prompt batch 04 (coherence refactor)
- domain/Tuning.kt single source for thresholds; ChatViewModel companion no longer holds them. domain/MemoryPolicy.kt (MemoryInput, MemoryDecision) drives cacheKey, cacheJob, localJob and memoryJob in generate(); MemoryPolicyTest has six cases.
- generate() now calls tryMemoryAnswer, fallbackToBrain and rememberAnswer (pure moves; memoryJob is created after the decision).
- SKILL.md: voice bullets removed (no voice classes exist yet), timing numbers aligned with FreeLlmApp and RouterConfig, "Tuning and policy" section added.
- Comments removed from all .kt files (24 files, 59 lines) with a one-off script that was then deleted.

## Prompt batch 05 (speed and limits)
- Setting side_tasks (sideTasks, default true). maybeSummarize and both Verifier launches skip when it is off or Router.minPressure(targets) >= 0.8. Test: RouterTest.minPressureIsZeroForEmptyList.
- Router.hedgeLosses (AtomicInteger) counts cancelled hedge lanes; Usage screen shows it (HedgeLossRow); test: RouterHedgeTest.hedgeLaneWinCountsOneLoss.
- Not compiled locally. Run ./gradlew testDebugUnitTest first. Next: 06-quality-guards.md.

## Audit round (speed, stability, UI)
- Static audit only (no Android SDK in the sandbox): string parity ar/en is 736/736 with matching format args, no undefined R.string, no duplicate names, imports of project symbols resolve, braces balanced.
- Reviewed OpenAiClient stream cleanup (watchdogs cancelled in finally, call cancelled on job cancel, response closed with use), Workspace path safety (canonical path check), TextImport and Attachments zip reads (entry size limits), Markdown stable split and remember keys, lazy list keys, startup path.
- FreeLlmApp.onCreate: SecretStore and the Room database are now initialised on Dispatchers.IO right after launch so the first screen no longer waits on the Keystore or the database open on the main thread.
- Not changed on purpose: keystore rotation (open decision), abiFilters (native libs not verified for other ABIs).
- Next: run ./gradlew testDebugUnitTest, then measure cold start on device before and after.

## Round 16 (vision names, duplicate screen removal)
- data/ProviderManager.kt: looksVision(id) replaces the inline regex for custom and Ollama models; it also matches qwen-vl, pixtral, internvl, moondream, molmo, smolvlm, gpt-4o and gpt-4.1, llama 4, mistral-small 3, gemini, and rejects gemma3 1b and 270m, embed, whisper, tts. Test: VisionNameTest.
- Removed the Model status screen (StatusScreen, route status, settings row, onStatus parameter, StatusArt): Model health shows the same states and more. Removed strings model_status, brain_title, brain_learn_mode_desc, project_card_share, zip_ready in both locales (731 each).
- Image path reviewed: images are downscaled to MAX_SIDE, flattened and saved as JPEG 85 with EXIF rotation, sent as image_url parts, routed only to models flagged vision, with a longer first-token window.
- Candidates not removed yet (need a decision): Instant local replies (brain_local_first), the two overlapping verification toggles (verify_answers and verify_factual).
- Not compiled locally. Run ./gradlew testDebugUnitTest first.

## Round 17 (feature removal)
- Removed Instant local replies: setting brain_local_first (SettingsStore field, key, flow, setter), settings row, MemoryInput.localFirst, MemoryDecision.useLocal, localJob and the local branch of ChatViewModel.tryMemoryAnswer. The brain still serves as the last-resort fallback (fallbackToBrain) and for memory-boosted answers; LocalBrain.bestStrict stays because LocalBrainTest covers it.
- Removed both verification features: settings verify_answers and verify_factual (fields, keys, flows, setters, toggle rows), the Verifier object and VerifyResult in domain/AnswerPolicy.kt, and the two background verification blocks in ChatViewModel. Deleted VerifierPlainTest and the three Verifier tests in AnswerTest; MemoryPolicyTest rewritten without local-first cases.
- Strings removed in both locales: verify_answers(_desc), verify_factual_title/desc, brain_local_first(_desc), local_answer_note (724 each).
- Old DataStore keys for removed settings are simply ignored.
- Not compiled locally. Run ./gradlew testDebugUnitTest first.

## Visual effects round
- Fx.kt holds every new effect; one master switch (set_visual_fx) feeds LocalFx and also respects LocalReduceMotion through fxOn().
- Composer: Claude-style card, attach button plus model chip on the bottom row, send burst, large pending thumbnails that fly to the bubble.
- Streaming: GlowStar with cycling thinking text, word fade through rememberFadeTail, SwitchChip on model switch.
- Images: ScanOverlay on the user thumbnail and GradientProgress under the waiting row.
- ModelSheet: providers and models sorted ready, cooling, then dead.

## Live voice cut fix
- LiveSession no longer interrupts the reply on low mic loudness (old gate 0.35 for 300 ms fired on room noise and speaker echo). Barge-in now needs recognized user speech (4+ letters, not a substring of the last spoken sentences) or very loud input (above 0.92 for 900 ms).

## Live screen redesign
- ui/live/LiveFx.kt: LiveBackdrop (state-colored glow rising from the bottom, driven by mic level), LayeredOrb (three orbiting blobs, rings when speaking or when the mic is loud, sweep while thinking), LiveWords (large text revealed word by word).
- Orb() uses LayeredOrb when fxOn() and the old drawing (PlainOrb) otherwise. LiveScreen keeps the same three buttons, now inside a translucent pill; the old two-line text stays when effects are off.

## Live listening hang fix
- SystemDictation.onResults now always emits a final (blank when the recognizer returns nothing); before, an empty result left engineOn true forever and nothing restarted listening. Dictation.kt ignores blank finals but still leaves the listening state.
- LiveSession: after every spoken reply the recognizer is restarted fresh (afterSpeech uses beginListening(fresh = true)), a 2 s health loop restarts the engine when it has been silent for 6 s or is off during Listening/Speaking, and ERROR_RECOGNIZER_BUSY waits 700 ms and is not counted as a failure.

## Status line, local mic and localized strings
- FreeLlmApp.localized() returns a context that follows the in-app language; ChatViewModel and Speaker now use it, so router status lines (attempt, adaptive note) no longer fall back to the device language.
- StatusBlock (Fx.kt): single shimmering status line with a small star, thin gradient progress with percent, and one pill for "try another model" only after the stall delay. The old layout remains when effects are off.
- Voice input defaults to offline with ACCURATE_Q (small q5_1, about 181 MB, suited to 4 GB RAM phones). The first mic tap without any installed model offers the download in a dialog with progress, or the system service as a fallback.

## Local AI (offline voice chat) and top bar background
- Chat top bar is transparent; the calm gradient is drawn on a Box around the whole Scaffold (only while the chat is empty), so the status bar and top bar share the chat background.
- Local TTS: LocalTts (CloudTts, id "local") runs sherpa-onnx through LocalTtsRuntime (single OfflineTts, mutex, released after 90 s idle). Voices: Kareem (Piper VITS) and Nabra (Kokoro Arabic int8), downloaded as .tar.bz2 from the sherpa-onnx tts-models release and extracted by TarExtract (commons-compress) into filesDir/local_tts/<id>. Non-Arabic sentences fall back to system TTS; when a cloud engine is selected and there is no network, Speaker.effectiveEngine switches to local if a voice is installed.
- sherpa-onnx comes from a Gradle task (fetchSherpa): jniLibs for arm64-v8a from the release tarball and Tts.kt from the same tag, into build/generated/sherpa. Version via -PSHERPA_VERSION (default 2.0.4); offline builds use -PSHERPA_DIR pointing at a folder with jniLibs/arm64-v8a and Tts.kt. Keep rules for com.k2fsa.sherpa.onnx are required because JNI reads fields by name.
- Local LLM: LiteRT-LM (litertlm-android 0.18.0) behind LocalLlmRuntime/LocalLlm. A Target with providerId LOCAL_PROVIDER is added by ProviderManager according to the setting local_llm_mode (off, fallback, only). HybridTransport sends that provider to LocalLlm and everything else to OpenAiClient. Router.order puts the local target last, or first when Router.localFirst says there is no network; it is never picked as a hedge.
- Models: Qwen3-0.6B.litertlm (586 MB, default for 4 GB phones, thinking disabled with /no_think) and gemma-4-E2B-it.litertlm (2.6 GB); a custom .litertlm can be imported. LocalPrompt compacts the system prompt (head and tail) and the history to about 2400 characters.
- LiveSession.start preloads the local engines. Settings > Local AI (route local_ai) holds the mode, voices and models.
- Not compiled or run on a device in the environment that wrote this; verify the Kotlin API names of sherpa-onnx and LiteRT-LM first if the build fails.
- Toolchain: litertlm-android 0.18.0 ships Kotlin 2.4 metadata, so the build moved to Kotlin 2.4.21, KSP 2.3.11 (versions are no longer tied to Kotlin), AGP 8.13.0, Gradle 8.13, Room 2.8.4, kotlinx-serialization 1.9.0, coroutines 1.11.0 and compileSdk 36. The old android.kotlinOptions block became a top-level kotlin { compilerOptions } block.
