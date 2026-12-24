package com.vishu.jarvis2

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSafetyPolicyTest {
    @Test fun autoSendIsOptIn() {
        assertFalse(AgentSafetyPolicy.autoSendEnabled(false))
        assertTrue(AgentSafetyPolicy.autoSendEnabled(true))
    }

    @Test fun visualActionRequiresExactCurrentFrame() {
        assertFalse(AgentSafetyPolicy.isCurrentScreenshot(null, byteArrayOf(1)))
        assertFalse(AgentSafetyPolicy.isCurrentScreenshot(byteArrayOf(1), null))
        assertFalse(AgentSafetyPolicy.isCurrentScreenshot(byteArrayOf(1), byteArrayOf(2)))
        assertTrue(AgentSafetyPolicy.isCurrentScreenshot(byteArrayOf(1, 2), byteArrayOf(1, 2)))
    }

    @Test fun completionNeedsReadableEvidence() {
        assertFalse(AgentSafetyPolicy.hasVisibleCompletionEvidence(true, null))
        assertFalse(AgentSafetyPolicy.hasVisibleCompletionEvidence(true, "  "))
        assertFalse(AgentSafetyPolicy.hasVisibleCompletionEvidence(false, "Saved"))
        assertTrue(AgentSafetyPolicy.hasVisibleCompletionEvidence(true, "Message sent"))
    }
}
