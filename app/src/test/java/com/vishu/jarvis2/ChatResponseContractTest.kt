package com.vishu.jarvis2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ChatResponseContractTest {
    @Test
    fun parsesSeparateScreenAndSpeechChannels() {
        val raw = """{"heard":"","ui_markdown":"**Answer**\n\n- One\n- Two","voice_script":"Short spoken answer.","links":[{"title":"Official docs","url":"https://example.org/docs","description":"Reference"}],"follow_ups":["Show an example"],"mood":"friendly","actions":[]}"""
        val parsed = Llm.parse(raw)
        assertNotNull(parsed)
        assertEquals("**Answer**\n\n- One\n- Two", parsed!!.optString("ui_markdown"))
        assertEquals("Short spoken answer.", parsed.optString("voice_script"))
        assertEquals("https://example.org/docs", parsed.optJSONArray("links")!!.optJSONObject(0)!!.optString("url"))
        assertEquals("Show an example", parsed.optJSONArray("follow_ups")!!.optString(0))
    }

    @Test
    fun recoversSpeakableFieldsFromTruncatedJson() {
        val raw = """{"heard":"","ui_markdown":"The visible answer is still arriving","voice_script":"A short spoken answer"""
        val parsed = Llm.parse(raw)
        assertNotNull(parsed)
        assertEquals("The visible answer is still arriving", parsed!!.optString("ui_markdown"))
        assertEquals("A short spoken answer", parsed.optString("voice_script"))
    }

    @Test
    fun keepsLegacySayAndDisplayRepliesReadable() {
        val parsed = Llm.parse("""{"say":"Hello","display":"**Hello there**"}""")
        assertNotNull(parsed)
        assertEquals("Hello", parsed!!.optString("say"))
        assertEquals("**Hello there**", parsed.optString("display"))
    }

    @Test
    fun rejectsNonJsonProviderOutput() {
        assertNull(Llm.parse("This is plain text without the response contract."))
    }
}
