package app.suri.assistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper

/**
 * Bridge into the Termux-side S.U.R.I. — the RUN_COMMAND intent runs
 * scripts inside the Termux sandbox with its files, brain and memory.
 * Requires com.termux.permission.RUN_COMMAND (auto-granted dialog on
 * first use, because Termux declares it as a custom permission).
 */
object Bridge {
    private const val ACTION_RUN_COMMAND = "com.termux.app.RUN_COMMAND"
    private const val TERMUX_BIN = "/data/data/com.termux/files/usr/bin/bash"
    private const val KIT = "/data/data/com.termux/files/home/suri-level0"

    private fun toast(context: Context, msg: String) {
        // may be called from a worker thread — toasts need the main looper
        Handler(Looper.getMainLooper()).post {
            android.widget.Toast.makeText(context, msg,
                android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /** All payloads travel as bash positional args ($1…), never spliced
     *  into the script text and never via stdin. */
    private fun runCommand(context: Context, script: String,
                           background: Boolean,
                           extraArgs: Array<String> = arrayOf()) {
        val i = Intent(ACTION_RUN_COMMAND)
            .setClassName("com.termux", "com.termux.app.RunCommandService")
            .putExtra("com.termux.RUN_COMMAND_PATH", TERMUX_BIN)
            .putExtra("com.termux.RUN_COMMAND_ARGUMENTS",
                arrayOf("-c", script) + extraArgs)
            .putExtra("com.termux.RUN_COMMAND_WORKDIR", KIT)
            .putExtra("com.termux.RUN_COMMAND_BACKGROUND", background)
        try {
            context.startService(i)
        } catch (e: Exception) {
            toast(context, "Termux bridge failed: ${e.message}")
        }
    }

    /** Import a voice-print enrolled in the APK into the kit. */
    fun sendPrint(context: Context, json: String) {
        val script = "mkdir -p \"$KIT\" && printf '%s' \"\$1\" > " +
            "\"$KIT/voice_lock.json\" && chmod 600 \"$KIT/voice_lock.json\" " +
            "&& termux-toast \"Voice-print imported — Termux SURI voice-locked\""
        runCommand(context, script, background = true,
            extraArgs = arrayOf("suri", json))
    }

    /** One-shot question → suri_ask.py answers, toasts and speaks.
     *  The question travels as bash $1 — never string-spliced into the
     *  script — so quotes inside it can't break the command. */
    fun askSuri(context: Context, question: String) {
        val script = "python \"$KIT/suri_ask.py\" \"\$1\""
        runCommand(context, script, background = true,
            extraArgs = arrayOf("suri", question))
    }

    /** Clipboard text → clipboard-in.txt inside the kit. */
    fun clipboardToTermux(context: Context, text: String) {
        val script = "printf '%s\\n' \"\$1\" > \"$KIT/clipboard-in.txt\" && " +
            "termux-toast \"Clipboard saved to clipboard-in.txt\""
        // Intent extras are size-limited — cap very large clipboards.
        runCommand(context, script, background = true,
            extraArgs = arrayOf("suri", text.take(50_000)))
    }

    /** Open the Termux app itself. */
    fun openTermux(context: Context) {
        try {
            context.startActivity(Intent().setComponent(
                ComponentName("com.termux", "com.termux.app.TermuxActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            toast(context, "Termux not installed")
        }
    }

    fun openUri(context: Context, uri: Uri) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            toast(context, "Koi app nahi mila: $uri")
        }
    }
}
