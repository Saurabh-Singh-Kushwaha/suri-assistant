package app.suri.assistant

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

/** Online AI brain (Gemini free tier). Only used when the user added a key in Setup. */
object Cloud {
    const val DEFAULT_MODEL = "gemini-2.5-flash"
    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("suri_settings", Context.MODE_PRIVATE)

    fun key(ctx: Context): String = prefs(ctx).getString("gemini_key", "")?.trim() ?: ""
    fun model(ctx: Context): String =
        prefs(ctx).getString("gemini_model", "")?.trim().takeUnless { it.isNullOrEmpty() } ?: DEFAULT_MODEL
    fun enabled(ctx: Context) = key(ctx).isNotEmpty() && prefs(ctx).getBoolean("ai_on", true)
    fun save(ctx: Context, key: String, model: String) {
        prefs(ctx).edit().putString("gemini_key", key.trim()).putString("gemini_model", model.trim()).apply()
    }

    sealed class Result {
        data class Ok(val plan: Plan) : Result()
        data class Fail(val offline: Boolean, val message: String) : Result()
    }

    /** Blocking; call from a worker thread. */
    fun plan(ctx: Context, system: String, history: List<Pair<Boolean, String>>, user: String): Result {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/${model(ctx)}:generateContent"
        var c: HttpURLConnection? = null
        return try {
            c = URL(url).openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 8000
            c.readTimeout = 25000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("x-goog-api-key", key(ctx))
            c.outputStream.use { it.write(Llm.geminiBody(system, history, user).toByteArray()) }
            val code = c.responseCode
            val body = (if (code in 200..299) c.inputStream else c.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = Llm.geminiError(body) ?: "HTTP $code"
                return Result.Fail(false, if (code == 429) "rate limit reached (free tier)" else msg)
            }
            val text = Llm.geminiText(body) ?: return Result.Fail(false, "empty answer")
            Result.Ok(Llm.parsePlan(text))
        } catch (e: java.io.IOException) {
            Result.Fail(true, e.message ?: "no connection")
        } catch (e: Exception) {
            Result.Fail(false, e.message ?: e.javaClass.simpleName)
        } finally { c?.disconnect() }
    }
}
