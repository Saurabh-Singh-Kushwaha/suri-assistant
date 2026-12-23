package app.suri.assistant

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** Permissions + hands-free switch, in the same night/pink look as the chat. */
class SetupActivity : Activity() {
    private class Row(val state: TextView, val check: () -> Boolean)

    private val rows = ArrayList<Row>()
    private lateinit var handsFree: Switch
    private var syncing = false

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        col.addView(TextView(this).apply {
            text = "👻 SURI setup"; textSize = 24f; setTextColor(Ui.TEXT)
            gravity = Gravity.CENTER_VERTICAL
        })
        col.addView(TextView(this).apply {
            text = "Only the microphone is needed to chat by voice. The rest unlock " +
                "extra phone controls."
            textSize = 14f; setTextColor(Ui.MUTED)
            setPadding(0, dp(4), 0, dp(12))
        })

        addRow(col, "Microphone + notifications",
            "Needed for voice chat and hands-free mode.",
            { checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED }) {
            val p = ArrayList<String>()
            p.add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(p.toTypedArray(), 1)
        }
        addRow(col, "Display over other apps",
            "Shows the \"listening\" chip in hands-free mode.",
            { Settings.canDrawOverlays(this) }) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")))
        }
        addRow(col, "Modify system settings",
            "Lets SURI change screen brightness.",
            { Settings.System.canWrite(this) }) {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:$packageName")))
        }
        addRow(col, "Accessibility service",
            "Back / home / recents and paste. On Android 13: Settings → Apps → SURI → ⋮ → " +
                "Allow restricted settings first.",
            { accessibilityOn() }) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        // hands-free
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.round(Ui.SURFACE, dp(16).toFloat())
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        card.addView(TextView(this).apply {
            text = "Hands-free \"Hey SURI\""; textSize = 17f; setTextColor(Ui.TEXT)
        })
        card.addView(TextView(this).apply {
            text = "Keeps listening in the background. Say \"Hey SURI, torch on\". " +
                "Everything appears in the chat. Say \"sleep\" to stop."
            textSize = 13f; setTextColor(Ui.MUTED)
            setPadding(0, dp(4), 0, dp(8))
        })
        handsFree = Switch(this).apply {
            text = "Hands-free mode"; setTextColor(Ui.TEXT)
            setOnCheckedChangeListener { _, on ->
                if (syncing) return@setOnCheckedChangeListener
                if (on) {
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                        PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
                        syncSwitch()
                    } else startForegroundService(Intent(this@SetupActivity,
                        AssistantService::class.java))
                } else stopService(Intent(this@SetupActivity, AssistantService::class.java))
            }
        }
        card.addView(handsFree)
        card.addView(TextView(this).apply {
            text = "Screen control: say \"click send\", \"tap the blue button at bottom right\", " +
                "\"swipe left\", \"scroll down\" or \"what's on the screen\". Needs accessibility."
            textSize = 13f; setTextColor(Ui.MUTED)
            setPadding(0, dp(14), 0, dp(8))
        })
        val prefs = getSharedPreferences("suri_settings", MODE_PRIVATE)
        card.addView(Switch(this).apply {
            text = "Ask before sensitive taps (send, pay, delete…)"; setTextColor(Ui.TEXT)
            isChecked = prefs.getBoolean("confirm_taps", true)
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("confirm_taps", on).apply() }
        })
        col.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

        // AI brain
        val ai = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.round(Ui.SURFACE, dp(16).toFloat())
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        ai.addView(TextView(this).apply {
            text = "AI brain (online)"; textSize = 17f; setTextColor(Ui.TEXT)
        })
        ai.addView(TextView(this).apply {
            text = "Optional. Paste a free Gemini API key (aistudio.google.com) so SURI understands " +
                "free-form English and Hinglish. When on, sentences SURI can't handle itself are " +
                "sent to Google's Gemini together with your remembered facts. Without a key " +
                "everything still works with the built-in commands."
            textSize = 13f; setTextColor(Ui.MUTED); setPadding(0, dp(4), 0, dp(8))
        })
        val keyBox = android.widget.EditText(this).apply {
            hint = "Gemini API key"; setHintTextColor(Ui.MUTED); setTextColor(Ui.TEXT)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(Cloud.key(this@SetupActivity)); setSingleLine()
        }
        val modelBox = android.widget.EditText(this).apply {
            hint = "Model (default ${Cloud.DEFAULT_MODEL})"; setHintTextColor(Ui.MUTED)
            setTextColor(Ui.TEXT); setSingleLine()
            setText(prefs.getString("gemini_model", ""))
        }
        ai.addView(keyBox); ai.addView(modelBox)
        ai.addView(android.widget.Button(this).apply {
            text = "Save AI settings"
            setOnClickListener {
                Cloud.save(this@SetupActivity, keyBox.text.toString(), modelBox.text.toString())
                android.widget.Toast.makeText(this@SetupActivity, "Saved", android.widget.Toast.LENGTH_SHORT).show()
            }
        })
        col.addView(ai, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Ui.BG); addView(col)
        })
    }

    private fun addRow(parent: LinearLayout, title: String, desc: String,
                       check: () -> Boolean, action: () -> Unit) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.round(Ui.SURFACE, dp(16).toFloat())
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        top.addView(TextView(this).apply {
            text = title; textSize = 17f; setTextColor(Ui.TEXT)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val state = TextView(this).apply { textSize = 15f }
        top.addView(state)
        card.addView(top)
        card.addView(TextView(this).apply {
            text = desc; textSize = 13f; setTextColor(Ui.MUTED)
            setPadding(0, dp(4), 0, 0)
        })
        card.setOnClickListener { action() }
        card.contentDescription = title
        parent.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        rows.add(Row(state, check))
    }

    private fun accessibilityOn(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val cn = ComponentName(this, AssistantAccessibilityService::class.java)
        return enabled.contains(cn.flattenToString()) ||
            enabled.contains(cn.flattenToShortString())
    }

    private fun syncSwitch() {
        syncing = true
        handsFree.isChecked = AssistantService.running
        syncing = false
    }

    override fun onResume() {
        super.onResume()
        for (r in rows) {
            val ok = r.check()
            r.state.text = if (ok) "✓ on" else "tap to enable"
            r.state.setTextColor(if (ok) Ui.MINT else Ui.PINK)
        }
        syncSwitch()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (code == 2 && res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED)
            startForegroundService(Intent(this, AssistantService::class.java))
        onResume()
    }
}
