package app.suri.assistant

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

/**
 * Online AI brain. Tries each provider that has a built-in key, in order, and
 * moves on quietly when one is offline, rate-limited or failing.
 * Keys are compiled in by the release build (see build.gradle); there is no key UI.
 */
object Cloud {
    private class Provider(val name: String, val key: String, val model: String,
                           val url: String, val gemini: Boolean)

    private fun providers(ctx: Context): List<Provider> {
        val p = ctx.applicationContext.getSharedPreferences("suri_settings", Context.MODE_PRIVATE)
        fun m(k: String, d: String) = p.getString(k, "")?.trim().takeUnless { it.isNullOrEmpty() } ?: d
        val list = ArrayList<Provider>()
        if (BuildConfig.GROQ_KEY.isNotBlank())
            list.add(Provider("Groq", BuildConfig.GROQ_KEY, m("groq_model", "llama-3.3-70b-versatile"),
                "https://api.groq.com/openai/v1/chat/completions", false))
        if (BuildConfig.CEREBRAS_KEY.isNotBlank())
            list.add(Provider("Cerebras", BuildConfig.CEREBRAS_KEY, m("cerebras_model", "llama-3.3-70b"),
                "https://api.cerebras.ai/v1/chat/completions", false))
        if (BuildConfig.GEMINI_KEY.isNotBlank()) {
            val g = m("gemini_model", "gemini-2.5-flash")
            list.add(Provider("Gemini", BuildConfig.GEMINI_KEY, g,
                "https://generativelanguage.googleapis.com/v1beta/models/$g:generateContent", true))
        }
        return list
    }

    /** True when at least one online brain is built in and the user hasn't switched AI off. */
    fun enabled(ctx: Context) = providers(ctx).isNotEmpty() &&
        ctx.applicationContext.getSharedPreferences("suri_settings", Context.MODE_PRIVATE)
            .getBoolean("ai_on", true)

    sealed class Result {
        data class Ok(val plan: Plan) : Result()
        data class Fail(val offline: Boolean, val message: String) : Result()
    }

    /** Blocking; call from a worker thread. Falls through the providers in order. */
    fun plan(ctx: Context, system: String, history: List<Pair<Boolean, String>>, user: String): Result {
        var last: Result.Fail = Result.Fail(true, "no AI configured")
        for (pr in providers(ctx)) {
            val r = call(pr, system, history, user)
            if (r is Result.Ok) return r
            last = r as Result.Fail
        }
        return last
    }

    private fun call(pr: Provider, system: String, history: List<Pair<Boolean, String>>,
                     user: String): Result {
        var c: HttpURLConnection? = null
        return try {
            c = URL(pr.url).openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 8000
            c.readTimeout = 25000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            if (pr.gemini) c.setRequestProperty("x-goog-api-key", pr.key)
            else c.setRequestProperty("Authorization", "Bearer " + pr.key)
            val body = if (pr.gemini) Llm.geminiBody(system, history, user)
            else Llm.openaiBody(pr.model, system, history, user)
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            val resp = (if (code in 200..299) c.inputStream else c.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = (if (pr.gemini) Llm.geminiError(resp) else Llm.openaiError(resp)) ?: "HTTP $code"
                return Result.Fail(false, if (code == 429) "${pr.name}: busy (rate limit)" else "${pr.name}: $msg")
            }
            val text = (if (pr.gemini) Llm.geminiText(resp) else Llm.openaiText(resp))
                ?: return Result.Fail(false, "${pr.name}: empty answer")
            Result.Ok(Llm.parsePlan(text))
        } catch (e: java.io.IOException) {
            Result.Fail(true, e.message ?: "no connection")
        } catch (e: Exception) {
            Result.Fail(false, "${pr.name}: ${e.message ?: e.javaClass.simpleName}")
        } finally { c?.disconnect() }
    }
}
