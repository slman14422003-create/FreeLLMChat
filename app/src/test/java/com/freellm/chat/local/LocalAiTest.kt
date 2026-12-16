package com.freellm.chat.local

import com.freellm.chat.data.local.LocalLlmModel
import com.freellm.chat.data.local.LocalMode
import com.freellm.chat.data.local.LocalPrompt
import com.freellm.chat.data.local.LocalVoice
import com.freellm.chat.data.local.TarExtract
import com.freellm.chat.data.local.TtsKind
import com.freellm.chat.data.local.VoiceLayout
import com.freellm.chat.data.voice.LocalTts
import com.freellm.chat.domain.ChatMode
import com.freellm.chat.domain.ChatMsg
import com.freellm.chat.domain.ChatTransport
import com.freellm.chat.domain.LOCAL_PROVIDER
import com.freellm.chat.domain.ModelDef
import com.freellm.chat.domain.RouteRequest
import com.freellm.chat.domain.Router
import com.freellm.chat.domain.Target
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LocalAiTest {
    @Test
    fun stripFirstDropsTopDirectory() {
        assertEquals("tokens.txt", TarExtract.stripFirst("vits-x/tokens.txt"))
        assertEquals("espeak-ng-data/en", TarExtract.stripFirst("./vits-x/espeak-ng-data/en"))
        assertNull(TarExtract.stripFirst("vits-x"))
        assertNull(TarExtract.stripFirst("vits-x/../../evil"))
    }

    @Test
    fun modeNormalizeDefaultsToFallback() {
        assertEquals(LocalMode.OFF, LocalMode.normalize("off"))
        assertEquals(LocalMode.ONLY, LocalMode.normalize("only"))
        assertEquals(LocalMode.FALLBACK, LocalMode.normalize("anything"))
    }

    @Test
    fun recommendedFollowsRam() {
        assertEquals(LocalLlmModel.QWEN3_06B, LocalLlmModel.recommended(3800))
        assertEquals(LocalLlmModel.GEMMA4_E2B, LocalLlmModel.recommended(11000))
    }

    @Test
    fun catalogUrlsAreWellFormed() {
        for (v in LocalVoice.values()) assertTrue(v.url.endsWith(".tar.bz2"))
        for (m in LocalLlmModel.values()) assertTrue(m.url.endsWith(".litertlm"))
        assertEquals(LocalVoice.KAREEM, LocalVoice.of("kareem"))
        assertNull(LocalVoice.of("none"))
    }

    @Test
    fun promptSingleTurnKeepsSystemAndNoThinkPrefix() {
        val p = LocalPrompt.build(listOf(ChatMsg("system", "Reply in Arabic."), ChatMsg("user", "hi")), noThink = true)
        assertTrue(p.startsWith("/no_think\n"))
        assertTrue(p.contains("Reply in Arabic."))
        assertTrue(p.endsWith("hi"))
    }

    @Test
    fun promptKeepsHeadAndTailOfLongSystem() {
        val system = "A".repeat(500) + "MIDDLE" + "B".repeat(500) + "END"
        val c = LocalPrompt.compactSystem(system)
        assertTrue(c.startsWith("AAAA"))
        assertTrue(c.endsWith("END"))
        assertTrue(!c.contains("MIDDLE"))
    }

    @Test
    fun promptDropsOldTurnsOverBudget() {
        val msgs = listOf(
            ChatMsg("user", "x".repeat(300)),
            ChatMsg("assistant", "y".repeat(300)),
            ChatMsg("user", "last question")
        )
        val p = LocalPrompt.build(msgs, noThink = false, budget = 320)
        assertTrue(p.contains("last question"))
        assertTrue(!p.contains("xxxx"))
    }

    @Test
    fun pcm16ClampsAndEncodesLittleEndian() {
        val b = LocalTts.pcm16(floatArrayOf(0f, 1f, -1f, 2f))
        assertEquals(8, b.size)
        assertEquals(0, b[0].toInt())
        assertEquals(0xFF.toByte(), b[2])
        assertEquals(0x7F.toByte(), b[3])
        assertEquals(0xFF.toByte(), b[6])
        assertEquals(0x7F.toByte(), b[7])
    }

    @Test
    fun layoutResolvesKokoroAndRejectsIncomplete() {
        val dir = File.createTempFile("voice", "d").also { it.delete(); it.mkdirs() }
        try {
            assertNull(VoiceLayout.resolve(LocalVoice.NABRA, dir))
            File(dir, "tokens.txt").writeText("a")
            File(dir, "model.int8.onnx").writeText("m")
            assertNull(VoiceLayout.resolve(LocalVoice.NABRA, dir))
            File(dir, "voices.bin").writeText("v")
            File(dir, "espeak-ng-data").mkdirs()
            val f = VoiceLayout.resolve(LocalVoice.NABRA, dir)
            assertNotNull(f)
            assertEquals(TtsKind.KOKORO, f!!.kind)
            assertTrue(f.model.endsWith("model.int8.onnx"))
            assertTrue(f.dataDir.endsWith("espeak-ng-data"))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun target(pid: String, priority: Int) = Target(
        providerId = pid,
        providerName = pid,
        baseUrl = "http://x",
        headers = emptyMap(),
        apiKey = "",
        model = ModelDef(id = "m$priority", provider = pid, displayName = "m", priority = priority),
        providerRank = priority
    )

    private fun router(): Router = Router(object : ChatTransport {
        override fun stream(target: Target, messages: List<ChatMsg>, maxTokens: Int?): Flow<String> = emptyFlow()
    })

    @Test
    fun localTargetIsLastUnlessOffline() {
        val r = router()
        val list = listOf(target(LOCAL_PROVIDER, 1), target("a", 2), target("b", 3))
        val req = RouteRequest(messages = emptyList(), mode = ChatMode.AUTO, pinnedKey = null, candidates = list)
        assertEquals(LOCAL_PROVIDER, r.order(req).last().providerId)
        r.localFirst = { true }
        assertEquals(LOCAL_PROVIDER, r.order(req).first().providerId)
    }
}
