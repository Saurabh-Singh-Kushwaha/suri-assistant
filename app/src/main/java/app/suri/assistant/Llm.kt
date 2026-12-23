package app.suri.assistant

import org.json.JSONArray
import org.json.JSONObject

/** What the AI decided: say something, maybe do a phone command, maybe search. */
data class Plan(val say: String, val doCmds: List<String>, val search: String?) {
    val doCmd: String? get() = doCmds.firstOrNull()
}

/** Pure helpers for the AI brain (prompt building + reply parsing); unit-tested. */
object Llm {
    /** Phone commands the AI may ask for; they go back through [Brain.parse]. */
    const val COMMANDS =
        "torch on | torch off | volume up | volume down | mute | max volume | " +
        "brightness up | brightness down | battery | time | date | weather in <city> | " +
        "open <app name> | call <number> | youtube <query> | go back | go home | recents | " +
        "click <button description> | long press <description> | type <text> | " +
        "swipe left|right|up|down | scroll up|down | what's on the screen | tell me a joke"

    fun systemPrompt(name: String?, facts: List<String>, hinglish: Boolean): String = buildString {
        append("You are SURI, the user's close friend and personal AI living in their Android phone, ")
        append("like Jarvis is to Tony Stark: warm, quick-witted, loyal, a little cheeky, never robotic or preachy. ")
        append("You genuinely understand free-form English and Hinglish (Hindi in Roman letters), slang, typos and mixed sentences.\n")
        append("Language: reply in the SAME language and tone the user uses")
        append(if (hinglish) " (they are writing Hinglish right now, so answer in natural Hinglish like a friend, e.g. 'arre bhai', 'chill kar')." else ".")
        append("\nEmotion: notice how the user feels (stressed, sad, excited, angry, bored, tired). ")
        append("Respond to the feeling first in one short human sentence, then help. Celebrate wins, comfort gently, ")
        append("joke when the mood is light. Don't lecture. If someone seems to be in real danger or crisis, be caring and ")
        append("encourage them to reach a trusted person or local emergency services.\n")
        append("Style: 1-3 short sentences, spoken aloud, no markdown, no lists, at most one emoji.\n")
        append("Phone control: when the user wants something done, put the steps in \"do\" as a JSON ARRAY of up to 5 ")
        append("commands, in order. Each command must be from this list: ").append(COMMANDS).append(".\n")
        append("Examples: \"WhatsApp pe Rahul ko hi bhej\" -> [\"open whatsapp\", \"click Rahul\", \"click message\", \"type hi\", \"click send\"]. ")
        append("\"thoda andhera hai\" -> [\"torch on\"]. Describe buttons the way a person would (\"the blue button at the bottom right\"). ")
        append("You cannot see the screen yourself, so keep targets simple and say if a step may need the user's help.\n")
        append("If you truly need fresh internet information (news, prices, scores, recent events), put a short query in ")
        append("\"search\" instead of guessing. Never invent facts, and never claim you did something you did not put in \"do\".\n")
        append("Answer ONLY with JSON: {\"say\": \"...\", \"do\": [] or [commands], \"search\": \"\" or a query}.\n")
        if (!name.isNullOrBlank()) append("The user's name is $name; use it naturally, not every line.\n")
        if (facts.isNotEmpty()) {
            append("Things the user told you to remember (use them like a friend would):\n")
            facts.take(30).forEach { append("- ").append(it).append('\n') }
        }
    }

    /** Request body for Gemini generateContent. [history] = (isUser, text) pairs, oldest first. */
    fun geminiBody(system: String, history: List<Pair<Boolean, String>>, user: String): String {
        val contents = JSONArray()
        for ((isUser, text) in history.takeLast(8)) {
            contents.put(JSONObject().put("role", if (isUser) "user" else "model")
                .put("parts", JSONArray().put(JSONObject().put("text", text))))
        }
        contents.put(JSONObject().put("role", "user")
            .put("parts", JSONArray().put(JSONObject().put("text", user))))
        return JSONObject()
            .put("system_instruction", JSONObject()
                .put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .put("generationConfig", JSONObject()
                .put("temperature", 0.7)
                .put("maxOutputTokens", 300)
                .put("responseMimeType", "application/json"))
            .toString()
    }

    /** Text of the first candidate, or null. */
    fun geminiText(resp: String): String? = try {
        JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
    } catch (e: Exception) { null }

    /** Error message from a Gemini error body, or null. */
    fun geminiError(resp: String): String? = try {
        JSONObject(resp).getJSONObject("error").optString("message").takeIf { it.isNotBlank() }
    } catch (e: Exception) { null }

    /** Turn the model's text into a [Plan]; tolerant of ```json fences and plain text. */
    fun parsePlan(text: String): Plan {
        var t = text.trim()
        if (t.startsWith("```")) t = t.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = t.indexOf('{')
        val end = t.lastIndexOf('}')
        if (start >= 0 && end > start) {
            try {
                val o = JSONObject(t.substring(start, end + 1))
                val cmds = ArrayList<String>()
                val d = o.opt("do")
                if (d is JSONArray) {
                    for (k in 0 until minOf(d.length(), 5)) {
                        val c = d.optString(k).trim()
                        if (c.isNotEmpty() && c != "null") cmds.add(c)
                    }
                } else if (d is String && d.trim().isNotEmpty() && d != "null") cmds.add(d.trim())
                return Plan(o.optString("say").trim(), cmds,
                    o.optString("search").trim().takeIf { it.isNotEmpty() && it != "null" })
            } catch (e: Exception) { }
        }
        return Plan(t, emptyList(), null)   // model answered in plain text: just say it
    }

    /** Request body for OpenAI-compatible chat APIs (Groq, Cerebras). */
    fun openaiBody(model: String, system: String, history: List<Pair<Boolean, String>>, user: String): String {
        val msgs = JSONArray()
        msgs.put(JSONObject().put("role", "system").put("content", system))
        for ((isUser, text) in history.takeLast(8))
            msgs.put(JSONObject().put("role", if (isUser) "user" else "assistant").put("content", text))
        msgs.put(JSONObject().put("role", "user").put("content", user))
        return JSONObject().put("model", model).put("messages", msgs)
            .put("temperature", 0.7).put("max_tokens", 400)
            .put("response_format", JSONObject().put("type", "json_object")).toString()
    }

    fun openaiText(resp: String): String? = try {
        JSONObject(resp).getJSONArray("choices").getJSONObject(0)
            .getJSONObject("message").getString("content")
    } catch (e: Exception) { null }

    fun openaiError(resp: String): String? = try {
        JSONObject(resp).getJSONObject("error").optString("message").takeIf { it.isNotBlank() }
    } catch (e: Exception) { null }
}
