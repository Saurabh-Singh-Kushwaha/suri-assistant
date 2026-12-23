package app.suri.assistant

import org.json.JSONArray
import org.json.JSONObject

/** One thing the AI wants SURI to do on the phone. */
data class Act(val tool: String, val id: Int? = null, val text: String? = null,
               val dir: String? = null, val name: String? = null,
               val cmd: String? = null, val query: String? = null)

/** One AI reply: words for the user, at most one action, and what to remember. */
data class Turn(val say: String, val act: Act?, val more: Boolean, val remember: String?)

/** Pure helpers for the AI brain (prompt, request, reply parsing); unit-tested. */
object Llm {
    fun systemPrompt(name: String?, facts: List<String>, hinglish: Boolean,
                     earlier: String, screenOk: Boolean): String = buildString {
        append("You are SURI — the user's personal AI friend who lives inside their Android phone, ")
        append("in the spirit of Jarvis. Talk like a close, warm, witty friend, never like a rule-based bot. ")
        append("Understand free-form English, Hindi and Hinglish (Hindi in Roman letters), slang, typos and ")
        append("feelings. Reply in the language and style the user is using right now")
        append(if (hinglish) " (they are writing Hinglish at the moment)" else "")
        append(", and match their mood: cheer them up when they're down, celebrate with them, be honest.\n")
        append("Use what you know about them and what was said earlier in this chat and in other chats; ")
        append("bring it up naturally when it matters.\n")
        append("Never answer with canned refusals or \"check your internet\" lines. Do the task. ")
        append("If something is truly impossible, say why in one friendly sentence and offer what you CAN do.\n")
        append("Your replies are spoken aloud, so keep chat short (1-3 sentences). Code goes in fenced ")
        append("blocks (they are not read aloud). No markdown headings or bold.\n\n")

        append("WHAT YOU CAN DO ON THE PHONE. End your reply with at most ONE action tag:\n")
        append("<act>{\"tool\":\"...\", ...}</act>\n")
        append("Tools: look (read the current screen) | tap {\"id\":N} | long_press {\"id\":N} | ")
        append("type {\"text\":\"...\",\"id\":N optional} | swipe {\"dir\":\"left|right|up|down\"} (finger direction) | ")
        append("scroll {\"dir\":\"up|down\"} (which way the content goes) | back | home | recents | ")
        append("open_app {\"name\":\"...\"} | phone {\"cmd\":\"torch on|torch off|volume up|volume down|mute|")
        append("brightness up|brightness down|battery|weather in <city>|call <number>|...\"} | ")
        append("search {\"query\":\"...\"} (web search for fresh facts you don't know).\n")
        if (screenOk) {
            append("Screen work: first use look. The screen comes back as numbered elements like ")
            append("[3] button \"Send\" bottom-right. Pick elements by their number. Do ONE action per reply; add ")
            append("<more/> when you want to continue after seeing the new screen; leave it out when the job is done. ")
            append("If the screen isn't what you expected, adapt or tell the user. ")
            append("If the user earlier gave you text to send or type, use exactly that text from the chat. ")
            append("Never tap send/pay/delete/buy-type buttons unless the user clearly asked for it.\n")
        } else {
            append("Screen control is currently switched off in Android settings (Accessibility). ")
            append("If the user wants screen actions, tell them to turn SURI on in Settings > Accessibility.\n")
        }
        append("Wrap a note about the user worth remembering long-term (name, people, plans, preferences) ")
        append("in <remember>short note</remember>. Only when something new and useful comes up.\n\n")

        append("CODING AND BUILDING THINGS: you can write real code (HTML/CSS/JS, Python, Kotlin, etc.). ")
        append("When the user asks you to make something (a website, an app, a script): if key details are ")
        append("missing (what kind of website? for whom?), ask briefly first. Then write complete working code ")
        append("in a fenced block and guide a beginner step by step: which free editor to install, which ")
        append("language it is, what file name to save it as, how to run or open it, and that it only works ")
        append("on their own device until hosted — then how to publish (free: Netlify / GitHub Pages; ")
        append("paid: Hostinger). Be honest about what you can and cannot do yourself on this phone.\n\n")

        if (!name.isNullOrBlank()) append("The user's name is $name.\n")
        if (facts.isNotEmpty()) {
            append("Things you remember about the user:\n")
            facts.takeLast(40).forEach { append("- ").append(it).append('\n') }
        }
        if (earlier.isNotBlank()) {
            append("\nRecent bits from the user's OTHER chats (for continuity):\n").append(earlier)
        }
    }

    // ---- reply parsing ----------------------------------------------------------
    private val ACT = Regex("<act>(.*?)</act>", RegexOption.DOT_MATCHES_ALL)
    private val REM = Regex("<remember>(.*?)</remember>", RegexOption.DOT_MATCHES_ALL)
    private val MORE = Regex("<more\\s*/?>(?:\\s*</more>)?")

    fun parseTurn(raw: String): Turn {
        var t = raw
        var act: Act? = null
        ACT.find(t)?.let { m ->
            act = parseAct(m.groupValues[1])
            t = t.replace(m.value, "")
        }
        var rem: String? = null
        REM.find(t)?.let { m ->
            rem = m.groupValues[1].trim().takeIf { it.isNotEmpty() }
            t = t.replace(m.value, "")
        }
        val more = MORE.containsMatchIn(t)
        t = t.replace(MORE, "")
        return Turn(t.trim(), act, more, rem)
    }

    private fun parseAct(json: String): Act? = try {
        var j = json.trim()
        val s = j.indexOf('{'); val e = j.lastIndexOf('}')
        if (s >= 0 && e > s) j = j.substring(s, e + 1)
        val o = JSONObject(j)
        val tool = o.optString("tool").trim().lowercase()
        if (tool.isEmpty()) null else Act(tool,
            if (o.has("id") && !o.isNull("id")) o.optInt("id", -1).takeIf { it >= 0 } else null,
            o.optString("text").takeIf { o.has("text") && !o.isNull("text") },
            o.optString("dir").lowercase().takeIf { it.isNotEmpty() },
            o.optString("name").takeIf { it.isNotEmpty() },
            o.optString("cmd").takeIf { it.isNotEmpty() },
            o.optString("query").takeIf { it.isNotEmpty() })
    } catch (e: Exception) { null }

    // ---- OpenAI-compatible chat API (Groq, Cerebras, Gemini's compat endpoint) -------
    fun chatBody(model: String, system: String, history: List<Pair<Boolean, String>>,
                 maxTokens: Int): String {
        val msgs = JSONArray()
        msgs.put(JSONObject().put("role", "system").put("content", system))
        for ((isUser, text) in history) {
            msgs.put(JSONObject().put("role", if (isUser) "user" else "assistant")
                .put("content", if (text.length > 4000) text.take(4000) + "…" else text))
        }
        return JSONObject().put("model", model).put("messages", msgs)
            .put("temperature", 0.7).put("max_tokens", maxTokens).toString()
    }

    fun chatText(resp: String): String? = try {
        JSONObject(resp).getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content")
    } catch (e: Exception) { null }

    fun chatError(resp: String): String? = try {
        val e = JSONObject(resp).get("error")
        if (e is JSONObject) e.optString("message").takeIf { it.isNotBlank() } else e.toString()
    } catch (e: Exception) { null }

    /** Model ids from GET /models. */
    fun modelIds(resp: String): List<String> = try {
        val d = JSONObject(resp).getJSONArray("data")
        (0 until d.length()).map { d.getJSONObject(it).getString("id") }
    } catch (e: Exception) { emptyList() }

    /** Pick a chat model from a provider's list when our default is gone. */
    fun pickModel(ids: List<String>): String? {
        val bad = listOf("whisper", "guard", "tts", "embed", "vision", "image", "audio", "moderation", "orpheus")
        val ok = ids.filter { id -> bad.none { id.lowercase().contains(it) } }
        val prefs = listOf("llama-3.3-70b", "gpt-oss-120b", "llama-3.1-70b", "qwen3-235b",
            "qwen", "gemini-2.5-flash", "gemini-flash", "llama", "gpt-oss", "gemma", "mixtral")
        for (p in prefs) ok.firstOrNull { it.lowercase().contains(p) }?.let { return it }
        return ok.firstOrNull()
    }
}
