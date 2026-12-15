package com.freellm.chat.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryPolicyTest {
    private fun base() = MemoryInput(
        cont = false, hasAtt = false, excluded = false, skipOnce = false, skipMemory = false,
        needsFresh = false, timeSensitive = false, pinned = false, lastIsUser = true, cacheable = true,
        greeting = false, hard = false, reasonOrCode = false, shortFollowUp = false,
        answerCache = true, recall = true
    )

    @Test fun plainQuestionUsesEverything() {
        val d = MemoryPolicy.decide(base())
        assertTrue(d.storeCache)
        assertTrue(d.lookupCache)
        assertTrue(d.useRecall)
    }

    @Test fun attachmentDisablesAll() {
        val d = MemoryPolicy.decide(base().copy(hasAtt = true))
        assertFalse(d.storeCache)
        assertFalse(d.lookupCache)
        assertFalse(d.useRecall)
    }

    @Test fun freshQuestionSkipsStore() {
        assertFalse(MemoryPolicy.decide(base().copy(needsFresh = true)).storeCache)
    }

    @Test fun hardQuestionIsNotStored() {
        assertFalse(MemoryPolicy.decide(base().copy(hard = true)).storeCache)
    }

    @Test fun excludedSkipsLookup() {
        assertFalse(MemoryPolicy.decide(base().copy(excluded = true)).lookupCache)
    }
}
