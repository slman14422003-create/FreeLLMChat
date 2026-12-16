@file:OptIn(ExperimentalMaterial3Api::class)

package com.freellm.chat.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.freellm.chat.FreeLlmApp
import com.freellm.chat.R
import com.freellm.chat.data.local.FetchResult
import com.freellm.chat.data.local.LocalLlmModel
import com.freellm.chat.data.local.LocalLlmRuntime
import com.freellm.chat.data.local.LocalMode
import com.freellm.chat.data.local.LocalTtsRuntime
import com.freellm.chat.data.local.LocalVoice
import kotlinx.coroutines.launch

private fun mb(bytes: Long): String = (bytes shr 20).toString() + " MB"

private fun voiceTitle(v: LocalVoice): Int = when (v) {
    LocalVoice.KAREEM -> R.string.local_voice_kareem
    LocalVoice.NABRA -> R.string.local_voice_nabra
}

private fun modelTitle(m: LocalLlmModel): Int = when (m) {
    LocalLlmModel.QWEN3_06B -> R.string.local_llm_qwen3
    LocalLlmModel.GEMMA4_E2B -> R.string.local_llm_gemma4
}

@Composable
fun LocalAiScreen(app: FreeLlmApp, onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val ai = app.localAi
    val mode by app.settings.localLlmMode.collectAsStateWithLifecycle(initialValue = LocalMode.FALLBACK)
    val voiceSel by app.settings.voiceLocalVoice.collectAsStateWithLifecycle(initialValue = LocalVoice.DEFAULT)
    val modelSel by app.settings.localLlmModel.collectAsStateWithLifecycle(initialValue = LocalLlmModel.DEFAULT)
    val engine by app.settings.voiceEngine.collectAsStateWithLifecycle(initialValue = "system")
    val vProgress by ai.voices.progress.collectAsStateWithLifecycle()
    val vResult by ai.voices.result.collectAsStateWithLifecycle()
    val mProgress by ai.models.progress.collectAsStateWithLifecycle()
    val mResult by ai.models.result.collectAsStateWithLifecycle()
    var refresh by remember { mutableIntStateOf(0) }
    var importOk by remember { mutableStateOf<Boolean?>(null) }
    val ramMb = remember {
        val am = ctx.getSystemService(android.app.ActivityManager::class.java)
        val mi = android.app.ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        (mi.totalMem shr 20).toInt()
    }
    val ttsNative = remember { LocalTtsRuntime.available() }
    val llmNative = remember { LocalLlmRuntime.available() }

    val ramWarn = stringResource(R.string.local_ram_warn)
    val extracting = stringResource(R.string.local_extracting)
    val msgDone = stringResource(R.string.whisper_done)
    val msgSpace = stringResource(R.string.whisper_err_space)
    val msgFailed = stringResource(R.string.whisper_err_failed)
    val msgDenied = stringResource(R.string.local_err_denied)
    val msgImportBad = stringResource(R.string.whisper_import_bad)
    val msgImportOk = stringResource(R.string.whisper_import_ok)

    fun text(r: FetchResult): String = when (r) {
        FetchResult.OK -> msgDone
        FetchResult.NO_SPACE -> msgSpace
        FetchResult.DENIED -> msgDenied
        FetchResult.FAILED, FetchResult.BAD_SIZE -> msgFailed
    }

    LaunchedEffect(vProgress, mProgress) { refresh++ }
    LaunchedEffect(vResult) {
        val r = vResult ?: return@LaunchedEffect
        ai.voices.result.value = null
        refresh++
        if (r == FetchResult.OK && engine == "system") app.settings.setVoiceEngine("local")
        snack.showSnackbar(text(r))
    }
    LaunchedEffect(mResult) {
        val r = mResult ?: return@LaunchedEffect
        ai.models.result.value = null
        refresh++
        snack.showSnackbar(text(r))
    }
    LaunchedEffect(importOk) {
        val v = importOk ?: return@LaunchedEffect
        importOk = null
        refresh++
        snack.showSnackbar(if (v) msgImportOk else msgImportBad)
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val ok = ai.models.importCustom(uri)
            if (ok) app.settings.setLocalLlmModel(LocalLlmModel.CUSTOM)
            importOk = ok
        }
    }

    fun open(url: String) {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    Scaffold(
        containerColor = cs.background,
        topBar = { AppTopBar(stringResource(R.string.local_ai_title), onBack) },
        snackbarHost = { SnackbarHost(snack) }
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Text(stringResource(R.string.local_ai_intro), color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = Spacing.sm))
            if (!ttsNative || !llmNative) {
                Text(stringResource(R.string.local_native_missing), color = cs.error, modifier = Modifier.padding(horizontal = Spacing.sm))
            }

            SectionLabel(stringResource(R.string.local_section_mode))
            SettingsGroup(Modifier.appear(0)) {
                val modes = listOf(
                    LocalMode.OFF to (R.string.local_mode_off to R.string.local_mode_off_desc),
                    LocalMode.FALLBACK to (R.string.local_mode_fallback to R.string.local_mode_fallback_desc),
                    LocalMode.ONLY to (R.string.local_mode_only to R.string.local_mode_only_desc)
                )
                for ((id, res) in modes) {
                    SettingsRow(
                        Icons.Outlined.Tune,
                        stringResource(res.first),
                        stringResource(res.second),
                        onClick = { scope.launch { app.settings.setLocalLlmMode(id) } },
                        trailing = {
                            RadioButton(
                                selected = LocalMode.normalize(mode) == id,
                                onClick = { scope.launch { app.settings.setLocalLlmMode(id) } }
                            )
                        }
                    )
                }
            }

            SectionLabel(stringResource(R.string.local_section_voices))
            SettingsGroup(Modifier.appear(1)) {
                val key = refresh
                for (v in LocalVoice.values()) {
                    val have = remember(key, vProgress) { ai.voices.installed(v) }
                    val running = vProgress?.id == v.id
                    val busy = vProgress != null && !running
                    val partial = remember(key, vProgress) { ai.voices.partialBytes(v) }
                    val sub = buildString {
                        append(mb(v.approxBytes))
                        if (ramMb < v.minRamMb) append(" · ").append(ramWarn)
                        if (running) {
                            val p = vProgress
                            if (p != null && p.extracting) append(" · ").append(extracting)
                            else if (p != null && p.total > 0) append(" · ").append(((p.done * 100) / p.total).toInt()).append("%")
                        } else if (!have && partial > 0) append(" · ").append(mb(partial))
                    }
                    SettingsRow(
                        Icons.Outlined.RecordVoiceOver,
                        stringResource(voiceTitle(v)),
                        sub,
                        onClick = if (have) ({ scope.launch { app.settings.setVoiceLocalVoice(v.id) } }) else null,
                        trailing = {
                            Row {
                                IconButton(onClick = { open(v.pageUrl) }) { Icon(Icons.Outlined.Link, stringResource(R.string.whisper_open_link)) }
                                when {
                                    running -> IconButton(onClick = { ai.voices.cancel() }) {
                                        Icon(Icons.Outlined.Close, stringResource(R.string.whisper_cancel))
                                    }
                                    have -> {
                                        RadioButton(
                                            selected = voiceSel == v.id,
                                            onClick = { scope.launch { app.settings.setVoiceLocalVoice(v.id) } }
                                        )
                                        IconButton(onClick = {
                                            ai.voices.delete(v)
                                            refresh++
                                        }) { Icon(Icons.Outlined.DeleteOutline, stringResource(R.string.whisper_delete)) }
                                    }
                                    else -> IconButton(
                                        onClick = { ai.voices.startDownload(app.appScope, v) },
                                        enabled = !busy
                                    ) { Icon(Icons.Outlined.Download, stringResource(R.string.whisper_download)) }
                                }
                            }
                        }
                    )
                }
            }

            SectionLabel(stringResource(R.string.local_section_llm))
            Text(
                stringResource(R.string.local_llm_recommend, stringResource(modelTitle(LocalLlmModel.recommended(ramMb)))),
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.sm)
            )
            SettingsGroup(Modifier.appear(2)) {
                val key = refresh
                for (m in LocalLlmModel.values()) {
                    val have = remember(key, mProgress) { ai.models.installed(m) }
                    val running = mProgress?.id == m.id
                    val busy = mProgress != null && !running
                    val partial = remember(key, mProgress) { ai.models.partialBytes(m) }
                    val sub = buildString {
                        append(mb(m.approxBytes))
                        if (ramMb < m.minRamMb) append(" · ").append(ramWarn)
                        if (running) {
                            val p = mProgress
                            if (p != null && p.total > 0) append(" · ").append(((p.done * 100) / p.total).toInt()).append("%")
                        } else if (!have && partial > 0) append(" · ").append(mb(partial))
                    }
                    SettingsRow(
                        Icons.Outlined.Memory,
                        stringResource(modelTitle(m)),
                        sub,
                        onClick = if (have) ({ scope.launch { app.settings.setLocalLlmModel(m.id) } }) else null,
                        trailing = {
                            Row {
                                IconButton(onClick = { open(m.pageUrl) }) { Icon(Icons.Outlined.Link, stringResource(R.string.whisper_open_link)) }
                                when {
                                    running -> IconButton(onClick = { ai.models.cancel() }) {
                                        Icon(Icons.Outlined.Close, stringResource(R.string.whisper_cancel))
                                    }
                                    have -> {
                                        RadioButton(
                                            selected = modelSel == m.id,
                                            onClick = { scope.launch { app.settings.setLocalLlmModel(m.id) } }
                                        )
                                        IconButton(onClick = {
                                            ai.models.delete(m)
                                            refresh++
                                        }) { Icon(Icons.Outlined.DeleteOutline, stringResource(R.string.whisper_delete)) }
                                    }
                                    else -> IconButton(
                                        onClick = { ai.models.startDownload(app.appScope, m) },
                                        enabled = !busy
                                    ) { Icon(Icons.Outlined.Download, stringResource(R.string.whisper_download)) }
                                }
                            }
                        }
                    )
                }
                val hasCustom = remember(refresh) { ai.models.hasCustom() }
                SettingsRow(
                    Icons.Outlined.Folder,
                    stringResource(R.string.local_llm_import),
                    stringResource(R.string.local_llm_import_desc),
                    onClick = { pick.launch(arrayOf("*/*")) },
                    trailing = {
                        if (hasCustom) {
                            Row {
                                RadioButton(
                                    selected = modelSel == LocalLlmModel.CUSTOM,
                                    onClick = { scope.launch { app.settings.setLocalLlmModel(LocalLlmModel.CUSTOM) } }
                                )
                                IconButton(onClick = {
                                    ai.models.deleteCustom()
                                    refresh++
                                }) { Icon(Icons.Outlined.DeleteOutline, stringResource(R.string.whisper_delete)) }
                            }
                        }
                    }
                )
            }
        }
    }
}
