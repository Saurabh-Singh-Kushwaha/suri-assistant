package app.suri.assistant

import org.json.JSONArray
import org.json.JSONObject

/** What the AI decided: say something, maybe do a phone command, maybe search. */
data class Plan(val say: String, val doCmd: String?, val search: String?)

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
        append("You are SURI, a witty, loyal, concise voice assistant living inside the user's Android phone, ")
        append("in the spirit of Jarvis. Understand free-form English and Hinglish (Hindi in Roman letters). ")
        append("Reply in the SAME language and style the user uses")
        append(if (hinglish) " (they are writing Hinglish now)." else ".")
        append(" Keep replies short (1-3 sentences) — they are spoken aloud. No markdown.\n")
        append("You can control the phone. If the user wants an action, put ONE command from this list in \"do\": ")
        append(COMMANDS).append(".\n")
        append("If you truly need fresh internet information you don't know (news, prices, scores, recent events), ")
        append("put a short search query in \"search\" instead of guessing.\n")
        append("Never claim to have done something you didn't put in \"do\". Never invent facts.\n")
        append("Answer ONLY with JSON: {\"say\": \"...\", \"do\": \"\" or a command, \"search\": \"\" or a query}.\n")
        if (!name.isNullOrBlank()) append("The user's name is $name.\n")
        if (facts.isNotEmpty()) {
            append("Things the user told you to remember:\n")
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
                return Plan(o.optString("say").trim(),
                    o.optString("do").trim().takeIf { it.isNotEmpty() && it != "null" },
                    o.optString("search").trim().takeIf { it.isNotEmpty() && it != "null" })
            } catch (e: Exception) { }
        }
        return Plan(t, null, null)   // model answered in plain text: just say it
    }
}
