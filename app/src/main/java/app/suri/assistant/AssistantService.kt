package app.suri.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The always-on assistant loop (foreground service, mic type):
 *
 *   Android SpeechRecognizer hears "hey suri" (text wake, any voice)
 *     → chime + vibrate
 *     → 2.6 s AudioRecord capture of the command utterance
 *     → voice-print verify (only the enrolled voice passes)
 *     → SpeechRecognizer transcribes the spoken command
 *     → DeviceActions routes it; reply = toast + native TTS.
 *
 * Mic contention rule (Android allows one mic client at a time):
 * SpeechRecognizer and AudioRecord never run at the same moment —
 * capture happens strictly between recognition sessions.
 */
class AssistantService : Service() {
    companion object {
        @Volatile var running = false
            private set
        private const val CHANNEL = "suri"
        const val ACTION_STOP = "app.suri.assistant.STOP"
        @Volatile private var generation = 0
        private const val NOTIF_ID = 42
        private const val CAPTURE_SECONDS = 2.6
        private val WAKE_WORDS = listOf("hey suri", "ok suri", "hi suri",
            "suri", "syuri", "shuri")
        private val EXIT_WORDS = setOf("sleep", "stop listening", "so jao",
            "band ho jao", "bye", "goodbye", "good night", "shutdown",
            "shut down")
    }

    private lateinit var chip: OverlayChip
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        chip = OverlayChip(getSystemService(WindowManager::class.java))
        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) tts?.language = java.util.Locale.getDefault()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        if (intent?.action == ACTION_STOP) {
            running = false
            stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }
        // Always satisfy the startForegroundService() contract first.
        try {
            startInForeground()
        } catch (e: Exception) {
            toast("Could not start listening: ${e.message}")
            running = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY
        running = true
        val myGen = ++generation
        Thread { loop(myGen) }.start()
        return START_NOT_STICKY
    }

    private fun startInForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(
            CHANNEL, getString(R.string.notif_title),
            NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1,
            Intent(this, AssistantService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n: Notification = Notification.Builder(this, CHANNEL)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setSmallIcon(R.drawable.ic_stat_suri)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun loop(myGen: Int) {
        val print = currentPrint()
        if (print == null) {
            toast("Enroll your voice first — open SURI")
            finishUp(myGen)
            return
        }
        toast("SURI listening — 'hey suri' + command; 'sleep' to stop")
        while (running && generation == myGen) {
            try {
                if (!runOnce(myGen)) break
            } catch (e: Exception) {
                // never let one bad command kill the whole process
                chip.hide()
                toast("SURI error: ${e.javaClass.simpleName}")
                Thread.sleep(1000)
            }
        }
        finishUp(myGen)
    }

    /** One wake → verify → command cycle. false = user asked to sleep. */
    private fun runOnce(myGen: Int): Boolean {
        val wake = listen(12) ?: return true
        if (!containsWake(wake)) return true
        vibrate()
        // Step 1: voice check. Android's recognizer exposes no audio, so
        // the command is spoken once for the check, then once more for
        // transcription (the chip tells the user so).
        chip.show("SURI: voice check — kuch bhi bolo…")
        val pcm = capture(CAPTURE_SECONDS)
        val fresh = currentPrint()
        // fail closed: no usable audio or no print = no command
        if (fresh == null || pcm == null || !VoicePrint.verify(pcm, fresh)) {
            chip.show("Voice mismatch — sirf owner ki awaaz chalti hai")
            Thread.sleep(1200)
            chip.hide()
            return true
        }
        if (!running || generation != myGen) return true
        chip.show("Verified ✓ — ab command bolo…")
        val cmd = listen(8)
        chip.hide()
        if (cmd.isNullOrBlank()) {
            toast("Didn't catch that — phir se bolo")
            return true
        }
        val text = stripWake(cmd)
        if (text.isBlank()) {
            say("Maine kuch suna hi nahi — phir se bolo.")
            return true
        }
        if (text in EXIT_WORDS) {
            say("Sleeping. Notification se main hamesha wapas aaunga. " +
                "Good night!")
            return false
        }
        val reply = try {
            DeviceActions.handle(this, text)
        } catch (e: Exception) {
            "Ye kaam nahi ho paya: ${e.javaClass.simpleName}"
        }
        say(reply)
        return true
    }

    private fun finishUp(myGen: Int) {
        if (generation != myGen) return      // a newer loop took over
        running = false
        chip.hide()
        stopForeground(true)
        stopSelf()
    }

    private fun currentPrint() =
        getSharedPreferences("suri", MODE_PRIVATE)
            .getString("print", null)
            ?.let { VoicePrint.printFromJson(it) }

    private fun containsWake(text: String): Boolean {
        val t = " ${text.lowercase().trim()} "
        return WAKE_WORDS.any { t.contains(" $it ") }
    }

    private fun stripWake(text: String): String {
        var t = text.lowercase().trim()
        var changed = true
        while (changed && t.isNotEmpty()) {
            changed = false
            for (w in WAKE_WORDS.sortedByDescending { it.length }) {
                if (t.startsWith(w)) {
                    t = t.substring(w.length).trim(' ', ',', '.', '!', '?')
                    changed = true
                }
            }
        }
        return t
    }

    /** One recognition session; null on silence / error / timeout. */
    private fun listen(maxSeconds: Int): String? {
        val latch = CountDownLatch(1)
        var result: String? = null
        val srRef = java.util.concurrent.atomic.AtomicReference<SpeechRecognizer?>()
        val listener = object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                result = results?.getStringArrayList(
                    SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                latch.countDown()
            }

            override fun onError(error: Int) { latch.countDown() }
            override fun onPartialResults(p: Bundle?) {
                if (result == null) {
                    result = p?.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                }
            }

            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(type: Int, params: Bundle?) {}
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        // SpeechRecognizer must be created/used/destroyed on the main thread.
        mainHandler.post {
            try {
                val r = SpeechRecognizer.createSpeechRecognizer(this)
                r.setRecognitionListener(listener)
                srRef.set(r)
                r.startListening(intent)
            } catch (e: Exception) {
                latch.countDown()
            }
        }
        val finished = latch.await(maxSeconds.toLong(), TimeUnit.SECONDS)
        // Release the mic BEFORE returning: AudioRecord capture follows.
        val gone = CountDownLatch(1)
        mainHandler.post {
            try { srRef.get()?.cancel(); srRef.get()?.destroy() } catch (e: Exception) { }
            gone.countDown()
        }
        gone.await(2, TimeUnit.SECONDS)
        if (!finished || result == null) Thread.sleep(300)  // no hot loop on errors
        return if (finished) result else null
    }

    /** Raw PCM capture for the voice-print (16 kHz mono, fixed window). */
    private fun capture(seconds: Double): ShortArray? {
        val total = (seconds * VoicePrint.SR).toInt()
        val buf = ShortArray(total)
        val minBuf = AudioRecord.getMinBufferSize(VoicePrint.SR,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                VoicePrint.SR, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, total * 2))
        } catch (e: Exception) {
            return null
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return null
        }
        var read = 0
        try {
            rec.startRecording()
            while (read < total && running) {
                val n = rec.read(buf, read, minOf(1600, total - read))
                if (n <= 0) break
                read += n
            }
        } catch (e: Exception) {
            read = 0
        } finally {
            try { rec.stop() } catch (e: Exception) { /* already stopped */ }
            rec.release()
        }
        return if (read > VoicePrint.SR / 2) buf.copyOf(read) else null
    }

    private fun vibrate() {
        val v = getSystemService(Vibrator::class.java) ?: return
        v.vibrate(VibrationEffect.createOneShot(150,
            VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun say(reply: String) {
        toast(reply)
        if (ttsReady) {
            val pitch = VoicePrint.ttsPitch(currentPrint())
            tts?.setPitch(pitch.toFloat())
            tts?.speak(reply, TextToSpeech.QUEUE_FLUSH, null, "suri")
        }
    }

    private fun toast(text: String) {
        mainHandler.post {
            android.widget.Toast.makeText(this, text,
                android.widget.Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() {
        running = false
        generation++
        chip.hide()
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = Binder()
}
