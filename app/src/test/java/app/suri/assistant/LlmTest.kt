package app.suri.assistant

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmTest {
    @Test fun parsesPlans() {
        val p = Llm.parsePlan("""{"say":"Lights on, boss.","do":"torch on","search":""}""")
        assertEquals("Lights on, boss.", p.say); assertEquals("torch on", p.doCmd); assertNull(p.search)
        val f = Llm.parsePlan("```json\n{\"say\":\"Checking\",\"do\":\"\",\"search\":\"india vs aus score\"}\n```")
        assertNull(f.doCmd); assertEquals("india vs aus score", f.search)
        val plain = Llm.parsePlan("Just a sentence.")
        assertEquals("Just a sentence.", plain.say); assertTrue(plain.doCmds.isEmpty())
        val multi = Llm.parsePlan("""{"say":"On it","do":["open whatsapp","click Rahul","type hi","click send"],"search":""}""")
        assertEquals(listOf("open whatsapp", "click Rahul", "type hi", "click send"), multi.doCmds)
        val nul = Llm.parsePlan("""{"say":"ok","do":null,"search":null}""")
        assertNull(nul.doCmd); assertNull(nul.search)
    }

    @Test fun promptCarriesMemoryAndLanguage() {
        val s = Llm.systemPrompt("Saurabh", listOf("I like cricket"), true)
        assertTrue(s.contains("Saurabh") && s.contains("I like cricket") && s.contains("Hinglish right now"))
        assertTrue(s.contains("torch on") && s.contains("friend") && s.contains("Emotion"))
    }

    @Test fun requestBody() {
        val b = JSONObject(Llm.geminiBody("SYS", listOf(true to "hi", false to "hello"), "bhai light jala"))
        assertEquals("SYS", b.getJSONObject("system_instruction").getJSONArray("parts").getJSONObject(0).getString("text"))
        val c = b.getJSONArray("contents")
        assertEquals(3, c.length())
        assertEquals("model", c.getJSONObject(1).getString("role"))
        assertEquals("bhai light jala", c.getJSONObject(2).getJSONArray("parts").getJSONObject(0).getString("text"))
    }

    @Test fun responseAndError() {
        val ok = """{"candidates":[{"content":{"parts":[{"text":"{\"say\":\"hi\"}"}]}}]}"""
        assertEquals("{\"say\":\"hi\"}", Llm.geminiText(ok))
        assertNull(Llm.geminiText("{}"))
        assertEquals("API key not valid", Llm.geminiError("""{"error":{"code":400,"message":"API key not valid"}}"""))
    }

    @Test fun openAiFormat() {
        val b = JSONObject(Llm.openaiBody("m1", "SYS", listOf(true to "hi", false to "hello"), "kya haal"))
        assertEquals("m1", b.getString("model"))
        val m = b.getJSONArray("messages")
        assertEquals(4, m.length())
        assertEquals("system", m.getJSONObject(0).getString("role"))
        assertEquals("assistant", m.getJSONObject(2).getString("role"))
        assertEquals("kya haal", m.getJSONObject(3).getString("content"))
        assertEquals("{\"say\":\"hi\"}", Llm.openaiText("""{"choices":[{"message":{"content":"{\"say\":\"hi\"}"}}]}"""))
        assertNull(Llm.openaiText("{}"))
        assertEquals("bad key", Llm.openaiError("""{"error":{"message":"bad key"}}"""))
    }
}
