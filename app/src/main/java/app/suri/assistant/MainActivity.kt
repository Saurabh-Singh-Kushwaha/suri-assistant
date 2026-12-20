package app.suri.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Setup + enrollment UI. Everything is built in code (no layout XML).
 *
 * Enrollment = the kit's enroll.py, natively: 4 spoken sentences captured
 * with AudioRecord → VoicePrint.enroll → saved locally AND pushed into
 * the Termux kit (voice_lock.json) via the RUN_COMMAND bridge.
 */
class MainActivity : Activity() {
    private val sentences = listOf(
        "Hey Suri, what is my battery right now?",
        "Mujhe torch on karna hai, Suri.",
        "Open YouTube and search for some music.",
        "Aaj ka mausam kaisa hai, mere dost?",
    )
    private val captureSeconds = 3
    private lateinit var status: TextView
    @Volatile private var enrolling = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        // NOTE: addView(view, Int) means *index*, not margin — the original
        // passed pixel values there and crashed on launch. Use real margins.
        fun lp(bottom: Int) = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = bottom }

        val title = TextView(this).apply {
            text = "👻 SURI"
            textSize = 24f
            gravity = Gravity.CENTER
        }
        status = TextView(this).apply { textSize = 15f }
        layout.addView(title, lp(pad))
        layout.addView(status, lp(pad * 2))

        fun button(label: String, action: () -> Unit) =
            Button(this).apply { text = label; setOnClickListener { action() } }

        layout.addView(button("1. Grant microphone + notifications", {
            val perms = ArrayList<String>()
            perms.add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            // Termux bridge permission (dialog only if Termux is installed)
            perms.add("com.termux.permission.RUN_COMMAND")
            requestPermissions(perms.toTypedArray(), 1)
        }), lp(pad / 2))
        layout.addView(button("2. Allow draw-over-apps", {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")))
        }), lp(pad / 2))
        layout.addView(button("3. Allow Write Settings (brightness)", {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:$packageName")))
        }), lp(pad / 2))
        layout.addView(button("4. Enable accessibility (paste, back/home)", {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }), lp(pad / 2))
        layout.addView(button("Enroll my voice (4 sentences, ~30 s)", {
            enroll()
        }), lp(pad / 2))
        layout.addView(button("Start listening", {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
                startForegroundService(Intent(this, AssistantService::class.java))
                Toast.makeText(this, "S.U.R.I. listening", Toast.LENGTH_SHORT)
                    .show()
            } else {
                Toast.makeText(this, "Microphone permission first",
                    Toast.LENGTH_SHORT).show()
            }
        }), lp(pad / 2))
        layout.addView(button("Stop listening", {
            stopService(Intent(this, AssistantService::class.java))
        }), lp(pad / 2))

        val scroll = ScrollView(this)
        scroll.addView(layout)
        setContentView(scroll)
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        val p = getSharedPreferences("suri", MODE_PRIVATE)
            .getString("print", null)?.let { VoicePrint.printFromJson(it) }
        status.text = if (p == null) {
            "Not enrolled — listening stays off until you enroll your " +
                "voice. Do it once, ~30 s."
        } else {
            ("Voice-lock ON · threshold %.2f · pitch %s Hz · print stored " +
                "here and sent to the Termux kit.").format(p.threshold,
                    p.pitch?.toInt()?.toString() ?: "?")
        }
    }

    private fun enroll() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Microphone permission first", Toast.LENGTH_SHORT).show()
            return
        }
        if (AssistantService.running) {
            Toast.makeText(this, "Pehle 'Stop listening' dabao — mic busy hai.",
                Toast.LENGTH_LONG).show()
            return
        }
        if (enrolling) return
        enrolling = true
        Thread {
            val samples = ArrayList<ShortArray>()
            for ((i, line) in sentences.withIndex()) {
                val n = i + 1
                // the sentence stays on screen (a toast vanishes too fast)
                runOnUiThread {
                    status.text = "[$n/4] Starting in 3 s — read ALOUD:\n\n\"$line\""
                }
                Thread.sleep(3000)
                runOnUiThread {
                    status.text = "[$n/4] 🎙 Speak now…\n\n\"$line\""
                }
                val pcm = capture(captureSeconds)
                if (pcm != null) samples.add(pcm)
            }
            val print = VoicePrint.enroll(samples)
            enrolling = false
            runOnUiThread {
                if (print == null) {
                    refreshStatus()
                    Toast.makeText(this,
                        "Need at least 2 good clips — try again somewhere quiet.",
                        Toast.LENGTH_LONG).show()
                } else {
                    getSharedPreferences("suri", MODE_PRIVATE).edit()
                        .putString("print", VoicePrint.printToJson(print)).apply()
                    Bridge.sendPrint(this, VoicePrint.printToJson(print))
                    refreshStatus()
                    Toast.makeText(this,
                        "Voice-print saved — replies now pitch-matched to you.",
                        Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun capture(seconds: Int): ShortArray? {
        val total = seconds * VoicePrint.SR
        val buf = ShortArray(total)
        val minBuf = AudioRecord.getMinBufferSize(VoicePrint.SR,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                VoicePrint.SR, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, total * 2))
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
            while (read < total) {
                val n = rec.read(buf, read, minOf(1600, total - read))
                if (n <= 0) break
                read += n
            }
        } catch (e: Exception) {
            read = 0
        } finally {
            try { rec.stop() } catch (e: Exception) { /* fine */ }
            rec.release()
        }
        return if (read > VoicePrint.SR / 2) buf.copyOf(read) else null
    }
}
