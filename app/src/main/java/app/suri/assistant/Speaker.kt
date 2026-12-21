package app.suri.assistant

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Text-to-speech that queues until the engine is ready. */
class Speaker(ctx: Context) {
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
        text.substringBefore("\n\nSource:")
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("[*_#`]"), "")
            .trim()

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

    private fun say(s: String) {
        tts?.speak(s, TextToSpeech.QUEUE_FLUSH, null, "suri-" + System.nanoTime())
    }

    fun stop() { tts?.stop() }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
