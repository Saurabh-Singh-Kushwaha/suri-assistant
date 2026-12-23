package app.suri.assistant

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmTest {
    @Test fun parsesTurnWithAction() {
        val t = Llm.parseTurn("On it, boss! <act>{\"tool\":\"tap\",\"id\":7}</act><more/>")
        assertEquals("On it, boss!", t.say)
        assertEquals("tap", t.act!!.tool); assertEquals(7, t.act!!.id)
        assertTrue(t.more); assertNull(t.remember)
    }

    @Test fun parsesTypeAndRemember() {
        val t = Llm.parseTurn("Typing it.\n<act>{\"tool\":\"type\",\"text\":\"Hello \\\"friend\\\"\",\"id\":2}</act>" +
            "<remember>User's sister is Riya</remember>")
        assertEquals("type", t.act!!.tool)
        assertEquals("Hello \"friend\"", t.act!!.text); assertEquals(2, t.act!!.id)
        assertEquals("User's sister is Riya", t.remember)
        assertFalse(t.more)
        assertEquals("Typing it.", t.say)
    }

    @Test fun plainReplyAndCodeSurvive() {
        val code = "Here you go:\n```html\n<h1 class=\"a\">Hi {x}</h1>\n```\nSave it as index.html."
        val t = Llm.parseTurn(code)
        assertNull(t.act); assertEquals(code, t.say)
        assertNull(Llm.parseTurn("hi <act>not json</act>").act)
        val d = Llm.parseTurn("scroll <act>{\"tool\":\"scroll\",\"dir\":\"Down\"}</act>").act!!
        assertEquals("down", d.dir)
    }

    @Test fun promptCarriesMemoryAndLanguage() {
        val s = Llm.systemPrompt("Saurabh", listOf("I like cricket"), true, "Chat \"x\":\n  User: hi\n", true)
        assertTrue(s.contains("Saurabh") && s.contains("I like cricket") && s.contains("Hinglish at the moment"))
        assertTrue(s.contains("OTHER chats") && s.contains("<act>") && s.contains("Netlify"))
        assertTrue(Llm.systemPrompt(null, emptyList(), false, "", false).contains("switched off"))
    }

    @Test fun requestAndResponse() {
        val b = JSONObject(Llm.chatBody("m1", "SYS", listOf(true to "hi", false to "hello"), 500))
        assertEquals("m1", b.getString("model")); assertEquals(500, b.getInt("max_tokens"))
        val ms = b.getJSONArray("messages")
        assertEquals(3, ms.length())
        assertEquals("system", ms.getJSONObject(0).getString("role"))
        assertEquals("assistant", ms.getJSONObject(2).getString("role"))
        assertEquals("yo", Llm.chatText("""{"choices":[{"message":{"content":"yo"}}]}"""))
        assertNull(Llm.chatText("{}"))
        assertEquals("bad key", Llm.chatError("""{"error":{"message":"bad key"}}"""))
    }

    @Test fun picksAModel() {
        assertEquals("llama-3.3-70b-versatile", Llm.pickModel(
            listOf("whisper-large-v3", "llama-3.1-8b-instant", "llama-3.3-70b-versatile")))
        assertEquals("gpt-oss-120b", Llm.pickModel(listOf("llama-guard-4", "gpt-oss-120b", "tts-1")))
        assertNull(Llm.pickModel(listOf("whisper-1", "tts-1")))
        assertEquals(listOf("a", "b"), Llm.modelIds("""{"data":[{"id":"a"},{"id":"b"}]}"""))
    }
}
