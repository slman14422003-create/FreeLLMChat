package com.freellm.chat.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionNameTest {
    @Test
    fun knownVisionNamesMatch() {
        listOf("llava:13b", "qwen2.5vl:7b", "qwen3-vl:8b", "gemma3:12b", "pixtral-12b", "llama3.2-vision", "gpt-4o-mini", "moondream:latest")
            .forEach { assertTrue(it, looksVision(it)) }
    }

    @Test
    fun textOnlyNamesDoNotMatch() {
        listOf("llama3.1:8b", "mistral:7b", "deepseek-r1:7b", "gemma3:1b", "nomic-embed-text", "qwen2.5-coder:7b")
            .forEach { assertFalse(it, looksVision(it)) }
    }
}
