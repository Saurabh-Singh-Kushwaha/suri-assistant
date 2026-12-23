package app.suri.assistant

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Text-to-speech that queues until the engine is ready.
 *  Default voice is deliberately deep and a little slow (pitch 0.7). */
class Speaker(ctx: Context) {
    private val prefs = ctx.applicationContext
        .getSharedPreferences("suri_voice", Context.MODE_PRIVATE)
    @Volatile private var pitch = prefs.getFloat("pitch", 0.7f)
    @Volatile private var rate = prefs.getFloat("rate", 0.9f)
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    @Volatile private var failed = false
    private val pending = ArrayList<String>()
    @Volatile private var latch: CountDownLatch? = null

    init {
        tts = TextToSpeech(ctx.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val t = tts
                if (t != null) {
                    val inEn = Locale("en", "IN")
                    val r = t.setLanguage(inEn)
                    if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                        t.setLanguage(Locale.getDefault())
                    }
                    try {
                        val saved = prefs.getString("voice", null)
                        if (saved != null) {
                            t.voices?.firstOrNull { it.name == saved }?.let { t.voice = it }
                        }
                    } catch (e: Exception) { /* keep the default voice */ }
                    t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String?) {}
                        override fun onDone(id: String?) { latch?.countDown() }
                        @Deprecated("deprecated in API")
                        override fun onError(id: String?) { latch?.countDown() }
                        override fun onError(id: String?, code: Int) { latch?.countDown() }
                        override fun onStop(id: String?, interrupted: Boolean) { latch?.countDown() }
                    })
                }
                synchronized(pending) {
                    ready = true
                    pending.forEach { say(it) }
                    pending.clear()
                }
            } else {
                failed = true
            }
        }
    }

    /** What the voice should actually read: no links, no source lines. */
    fun speakable(text: String): String =
        Fmt.speakable(text).substringBefore("\n\nSource:")
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("[*_#`]"), "")
            .trim().let { if (it.length > 700) it.take(700).substringBeforeLast(' ') + "…" else it }

    fun speak(text: String) {
        val s = speakable(text)
        if (s.isEmpty() || failed) return
        synchronized(pending) {
            if (!ready) { pending.add(s); return }
        }
        say(s)
    }

    /** Speak and wait (used by hands-free mode so it doesn't hear itself). */
    fun speakAndWait(text: String, maxMs: Long = 20000) {
        val s = speakable(text)
        if (s.isEmpty() || failed) return
        val end = System.currentTimeMillis() + 3000
        while (!ready && !failed && System.currentTimeMillis() < end) Thread.sleep(100)
        if (!ready) return
        val l = CountDownLatch(1)
        latch = l
        say(s)
        l.await(maxMs, TimeUnit.MILLISECONDS)
    }

    // ---- voice settings (saved) ------------------------------------------------------
    private fun englishVoices() = try {
        tts?.voices?.filter { it.locale.language == "en" || it.locale.language == "hi" }
            ?.sortedWith(compareBy({ it.isNetworkConnectionRequired }, { it.name }))
            ?: emptyList()
    } catch (e: Exception) { emptyList() }

    /** Cycle to the next installed voice and say a sample. Returns a label. */
    fun nextVoice(): String {
        val t = tts ?: return "Voice engine isn't ready yet."
        val vs = englishVoices()
        if (vs.isEmpty()) return "No other voices are installed on this phone."
        val cur = try { t.voice?.name } catch (e: Exception) { null }
        val next = vs[(vs.indexOfFirst { it.name == cur } + 1).mod(vs.size)]
        t.voice = next
        prefs.edit().putString("voice", next.name).apply()
        say("I am SURI. How does this voice sound?")
        return "Voice ${vs.indexOf(next) + 1} of ${vs.size} (${next.name})"
    }

    fun deeper(): String { setPitch(pitch - 0.1f); return describePitch() }
    fun higher(): String { setPitch(pitch + 0.1f); return describePitch() }

    private fun setPitch(p: Float) {
        pitch = p.coerceIn(0.4f, 1.4f)
        prefs.edit().putFloat("pitch", pitch).apply()
        say("I am SURI. How does this voice sound?")
    }

    private fun describePitch() = "Voice pitch %.1f (lower = deeper)".format(pitch)

    private fun say(s: String) {
        tts?.setPitch(pitch)
        tts?.setSpeechRate(rate)
        tts?.speak(s, TextToSpeech.QUEUE_FLUSH, null, "suri-" + System.nanoTime())
    }

    fun stop() { tts?.stop() }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
