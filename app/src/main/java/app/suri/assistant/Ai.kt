package app.suri.assistant

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.HttpURLConnection
import java.net.URL

/**
 * The online brain. Tries Groq, then Cerebras, then Gemini (all speak the same
 * OpenAI-style chat API). Keys are compiled in at build time; there is no key
 * screen. When offline or when every provider fails, callers fall back quietly.
 */
object Ai {
    class Provider(val name: String, val base: String, val key: String, var model: String)

    sealed class Result {
        data class Ok(val text: String, val via: String) : Result()
        data class Fail(val message: String) : Result()
    }

    private val providers: List<Provider> by lazy {
        listOf(
            Provider("Groq", "https://api.groq.com/openai/v1", BuildConfig.GROQ_KEY,
                "llama-3.3-70b-versatile"),
            Provider("Cerebras", "https://api.cerebras.ai/v1", BuildConfig.CEREBRAS_KEY,
                "llama-3.3-70b"),
            Provider("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai",
                BuildConfig.GEMINI_KEY, "gemini-2.5-flash")
        ).filter { it.key.isNotBlank() }
    }

    private val cooldown = HashMap<String, Long>()
    @Volatile var lastError: String? = null
        private set

    fun configured() = providers.isNotEmpty()

    fun online(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Human-readable state for the ⋮ menu. */
    fun status(ctx: Context): String = buildString {
        if (!configured()) {
            append("No online AI is built into this copy of SURI, so I'm using my built-in brain.")
            return@buildString
        }
        append(if (online(ctx)) "Online AI brain: ready\n" else "Offline — using my built-in brain\n")
        for (p in providers) {
            append("• ${p.name} (${p.model})")
            val c = synchronized(cooldown) { cooldown[p.name] } ?: 0L
            if (c > System.currentTimeMillis()) append(" — resting for a bit")
            append('\n')
        }
        lastError?.let { append("Last problem: $it") }
    }.trim()

    fun chat(ctx: Context, system: String, history: List<Pair<Boolean, String>>,
             maxTokens: Int = 1800): Result {
        if (!configured()) return Result.Fail("no provider")
        if (!online(ctx)) return Result.Fail("offline")
        var err = "all providers failed"
        for (p in providers) {
            val until = synchronized(cooldown) { cooldown[p.name] } ?: 0L
            if (until > System.currentTimeMillis()) continue
            var r = call(p, system, history, maxTokens)
            if (r is Attempt.BadModel) {
                Llm.pickModel(models(p))?.let { p.model = it; r = call(p, system, history, maxTokens) }
            }
            when (val x = r) {
                is Attempt.Good -> { lastError = null; return Result.Ok(x.text, p.name) }
                is Attempt.Retry -> {
                    synchronized(cooldown) { cooldown[p.name] = System.currentTimeMillis() + x.restMs }
                    err = "${p.name}: ${x.message}"
                }
                is Attempt.BadModel -> err = "${p.name}: model not available (${x.message})"
                is Attempt.Down -> err = "${p.name}: ${x.message}"
            }
        }
        lastError = err
        return Result.Fail(err)
    }

    private sealed class Attempt {
        data class Good(val text: String) : Attempt()
        data class Retry(val message: String, val restMs: Long) : Attempt()
        data class BadModel(val message: String) : Attempt()
        data class Down(val message: String) : Attempt()
    }

    private fun call(p: Provider, system: String, history: List<Pair<Boolean, String>>,
                     maxTokens: Int): Attempt {
        var c: HttpURLConnection? = null
        return try {
            c = URL(p.base + "/chat/completions").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 6000
            c.readTimeout = 40000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Authorization", "Bearer ${p.key}")
            c.setRequestProperty("User-Agent", "SURI-Android")
            c.outputStream.use { it.write(Llm.chatBody(p.model, system, history, maxTokens).toByteArray()) }
            val code = c.responseCode
            val body = (if (code in 200..299) c.inputStream else c.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code in 200..299) {
                val t = Llm.chatText(body)
                if (t.isNullOrBlank()) Attempt.Down("empty answer") else Attempt.Good(t)
            } else {
                val msg = Llm.chatError(body) ?: "HTTP $code"
                when {
                    code == 429 -> Attempt.Retry("rate limit reached", 60_000)
                    code == 401 || code == 403 -> Attempt.Retry("key rejected ($msg)", 600_000)
                    (code == 400 || code == 404) && msg.contains("model", true) -> Attempt.BadModel(msg)
                    code >= 500 -> Attempt.Retry("server problem ($code)", 30_000)
                    else -> Attempt.Down(msg)
                }
            }
        } catch (e: java.io.IOException) {
            Attempt.Down(e.message ?: "no connection")
        } catch (e: Exception) {
            Attempt.Down(e.message ?: e.javaClass.simpleName)
        } finally { c?.disconnect() }
    }

    private fun models(p: Provider): List<String> {
        var c: HttpURLConnection? = null
        return try {
            c = URL(p.base + "/models").openConnection() as HttpURLConnection
            c.connectTimeout = 6000; c.readTimeout = 10000
            c.setRequestProperty("Authorization", "Bearer ${p.key}")
            if (c.responseCode !in 200..299) emptyList()
            else Llm.modelIds(c.inputStream.bufferedReader().use { it.readText() })
        } catch (e: Exception) { emptyList() } finally { c?.disconnect() }
    }
}
