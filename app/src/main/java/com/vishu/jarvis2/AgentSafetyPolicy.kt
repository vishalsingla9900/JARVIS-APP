package com.vishu.jarvis2

/** Small, deterministic guards shared by phone automation and its unit tests. */
internal object AgentSafetyPolicy {
    /** Auto-send is opt-in: absent/false settings must never silently enable it. */
    fun autoSendEnabled(storedValue: Boolean): Boolean = storedValue

    /** A visual action is valid only for the exact screenshot used to plan it. */
    fun isCurrentScreenshot(planned: ByteArray?, current: ByteArray?): Boolean =
        planned != null && current != null && planned.contentEquals(current)

    /** A done signal without a readable current screen is not verifiable completion. */
    fun hasVisibleCompletionEvidence(done: Boolean, screenText: String?): Boolean =
        done && !screenText.isNullOrBlank()
}
