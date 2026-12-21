package app.suri.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Hands-free mode (optional): say "hey suri …" any time. Everything heard
 * and said is also written to the chat, so the chat screen shows it.
 * Needs only the microphone — no voice-lock, no Termux, no other app.
 */
class AssistantService : Service() {
    companion object {
        @Volatile var running = false
            private set
        const val ACTION_STOP = "app.suri.assistant.STOP"
        private const val CHANNEL = "suri"
        private const val NOTIF_ID = 42
        @Volatile private var generation = 0
    }

    private lateinit var chip: OverlayChip
    private lateinit var speaker: Speaker
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        ChatStore.init(this)
        chip = OverlayChip(this)
        speaker = Speaker(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        if (intent?.action == ACTION_STOP) {
            running = false
            generation++
            stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }
        // startForegroundService() contract: always go foreground first.
        try {
            startInForeground()
        } catch (e: Exception) {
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
            CHANNEL, getString(R.string.notif_title), NotificationManager.IMPORTANCE_LOW))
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
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun loop(myGen: Int) {
        while (running && generation == myGen) {
            try {
                if (!cycle()) break
            } catch (e: Exception) {
                chip.hide()
                Thread.sleep(1000)
            }
        }
        if (generation == myGen) {
            running = false
            chip.hide()
            stopForeground(true)
            stopSelf()
        }
    }

    /** One wake → command round. false = stop hands-free. */
    private fun cycle(): Boolean {
        val heard = listen(10) ?: return true
        if (!Brain.containsWake(heard)) return true
        vibrate()
        var cmd = Brain.stripWake(heard)
        if (cmd.isBlank()) {
            chip.show("SURI: bolo…")
            cmd = listen(8) ?: ""
            chip.hide()
        }
        if (cmd.isBlank()) return true
        ChatStore.add(Msg(true, cmd))
        val parsed = Brain.parse(cmd)
        val reply = Actions.run(this, parsed)
        ChatStore.add(Msg(false, reply))
        speaker.speakAndWait(reply)
        return parsed !is Cmd.Sleep
    }

    /** One recognition session; null on silence / error / timeout. */
    private fun listen(maxSeconds: Int): String? {
        val latch = CountDownLatch(1)
        var result: String? = null
        val ref = AtomicReference<SpeechRecognizer?>()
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
        // SpeechRecognizer must live on the main thread.
        mainHandler.post {
            try {
                val r = SpeechRecognizer.createSpeechRecognizer(this)
                r.setRecognitionListener(listener)
                ref.set(r)
                r.startListening(intent)
            } catch (e: Exception) {
                latch.countDown()
            }
        }
        val finished = latch.await(maxSeconds.toLong(), TimeUnit.SECONDS)
        val gone = CountDownLatch(1)
        mainHandler.post {
            try { ref.get()?.cancel(); ref.get()?.destroy() } catch (e: Exception) { }
            gone.countDown()
        }
        gone.await(2, TimeUnit.SECONDS)
        if (!finished || result == null) Thread.sleep(300)
        return if (finished) result else null
    }

    private fun vibrate() {
        val v = getSystemService(Vibrator::class.java) ?: return
        v.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    override fun onDestroy() {
        running = false
        generation++
        chip.hide()
        speaker.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = Binder()
}
