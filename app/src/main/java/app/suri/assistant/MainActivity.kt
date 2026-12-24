package app.suri.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.InputType
import android.text.util.Linkify
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.TypefaceSpan
import android.widget.Toast
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView

/** The chat: type or talk; see what SURI heard and what it answers. */
class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var mic: TextView
    private lateinit var status: TextView
    private lateinit var speakBtn: TextView
    private lateinit var speaker: Speaker

    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var liveBubble: TextView? = null
    private var thinking: View? = null
    private var speakReplies = true

    private val onMsg: (Msg) -> Unit = { m -> ui.post { addBubble(m) } }

    // ---- UI construction ---------------------------------------------------------
    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChatStore.init(this)
        speaker = Speaker(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
        }

        // header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(8), dp(10))
        }
        header.addView(TextView(this).apply { text = "👻"; textSize = 30f })
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        titleCol.addView(TextView(this).apply {
            text = "SURI"; textSize = 20f; setTextColor(Ui.TEXT)
            typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.12f
        })
        status = TextView(this).apply { textSize = 12f; setTextColor(Ui.MINT); text = "● ready" }
        titleCol.addView(status)
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        speakBtn = iconButton("🔊", "Toggle spoken replies") { _ ->
            speakReplies = !speakReplies
            speakBtn.text = if (speakReplies) "🔊" else "🔇"
            if (!speakReplies) speaker.stop()
        }
        header.addView(speakBtn)
        header.addView(iconButton("＋", "New chat") { newChat() })
        header.addView(iconButton("⋮", "More options") { v -> showMenu(v) })
        root.addView(header)

        // messages
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(8))
        }
        scroll = ScrollView(this).apply { addView(list); isVerticalScrollBarEnabled = false }
        // whenever the chat grows (new bubble laid out), stick to the newest message
        list.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top > oldBottom - oldTop) scroll.post { scroll.scrollTo(0, list.height) }
        }
        // keyboard opening/closing or the app coming back also resizes the viewport
        scroll.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) scroll.post { scroll.scrollTo(0, list.height) }
        }
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // quick chips
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        for (c in listOf("Torch on", "Torch off", "Battery", "What time is it",
            "Weather in Delhi", "Search black holes", "12 times 7", "Open YouTube",
            "What do you remember")) {
            chipRow.addView(TextView(this).apply {
                text = c; textSize = 13f; setTextColor(Ui.TEXT)
                contentDescription = "Suggestion: $c"
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = Ui.round(Ui.SURFACE, dp(18).toFloat(), Ui.PINK_DIM, dp(1))
                setOnClickListener { send(c) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) })
        }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(chipRow)
        })

        // input bar
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(10))
        }
        input = EditText(this).apply {
            hint = "Message SURI…"
            setHintTextColor(Ui.MUTED); setTextColor(Ui.TEXT); textSize = 16f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            setSingleLine(true)
            background = Ui.round(Ui.SURFACE, dp(24).toFloat())
            setPadding(dp(18), dp(12), dp(18), dp(12))
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEND) { sendFromInput(); true } else false
            }
        }
        bar.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        mic = circleButton("🎙", "Microphone", Ui.SURFACE) { toggleVoice() }
        bar.addView(mic, LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(8) })
        bar.addView(circleButton("➤", "Send", Ui.PINK) { sendFromInput() },
            LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(8) })
        root.addView(bar)

        setContentView(root)
        if (ChatStore.all().isEmpty()) {
            ChatStore.add(Msg(false, "Hi, I'm SURI 👻\nTalk to me like a friend — type below or tap 🎙. " +
                "I can chat, remember things about you, search the web, write code, and use your " +
                "phone for you (open apps, tap buttons, type, scroll). Try “torch on” or just say what's up."))
        }
    }

    private fun iconButton(t: String, desc: String, onClick: (View) -> Unit) =
        TextView(this).apply {
            text = t; textSize = 22f; gravity = Gravity.CENTER
            setTextColor(Ui.TEXT)
            contentDescription = desc
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { onClick(it) }
        }

    private fun resetScreenForChat() {
        stopVoice()
        speaker.stop()
        Actions.resetConversation()
        list.removeAllViews()
        thinking = null
        liveBubble = null
    }

    private fun newChat() {
        resetScreenForChat()
        ChatStore.newChat()
        ChatStore.add(Msg(false, "New chat 👻 — what's up?"))
    }

    private fun openChat(id: String) {
        resetScreenForChat()
        ChatStore.switchTo(id)
        for (m in ChatStore.all()) addBubble(m)
    }

    private fun deleteChat(id: String) {
        val wasActive = id == ChatStore.activeId
        ChatStore.delete(id)
        if (wasActive) {
            resetScreenForChat()
            ChatStore.add(Msg(false, "Chat deleted 👻 — fresh start. What's up?"))
        }
    }

    private fun showHistory() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(6))
            setBackgroundColor(Ui.BG)
        }
        lateinit var dlg: AlertDialog
        fun fill() {
            body.removeAllViews()
            body.addView(TextView(this).apply {
                text = "＋  New chat"; textSize = 16f; setTextColor(Ui.MINT)
                contentDescription = "Start new chat"
                setPadding(dp(8), dp(12), dp(8), dp(12))
                setOnClickListener { dlg.dismiss(); newChat() }
            })
            val chats = ChatStore.list()
            if (chats.isEmpty()) body.addView(TextView(this).apply {
                text = "No saved chats yet."; setTextColor(Ui.MUTED); setPadding(dp(8), dp(8), dp(8), dp(8))
            })
            val df = java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.getDefault())
            for (c in chats) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                }
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    setOnClickListener { dlg.dismiss(); openChat(c.id) }
                }
                col.addView(TextView(this).apply {
                    text = (if (c.id == ChatStore.activeId) "● " else "") + c.title
                    textSize = 16f; setTextColor(Ui.TEXT); maxLines = 1
                })
                col.addView(TextView(this).apply {
                    text = df.format(java.util.Date(c.updated)) + " · ${c.msgs.size} messages"
                    textSize = 12f; setTextColor(Ui.MUTED)
                })
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(TextView(this).apply {
                    text = "🗑"; textSize = 20f; contentDescription = "Delete chat ${c.title}"
                    setPadding(dp(14), dp(8), dp(10), dp(8))
                    setOnClickListener { deleteChat(c.id); fill() }
                })
                body.addView(row)
            }
        }
        fill()
        dlg = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Chat history")
            .setView(ScrollView(this).apply { addView(body) })
            .setNegativeButton("Close", null).create()
        dlg.show()
    }

    private fun showMenu(anchor: View) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 1, 0, "What do you remember?")
        m.menu.add(0, 2, 1, "Change voice")
        m.menu.add(0, 3, 2, "Voice: deeper")
        m.menu.add(0, 4, 3, "Voice: higher")
        m.menu.add(0, 5, 4, "Chat history")
        m.menu.add(0, 7, 5, "Delete this chat")
        m.menu.add(0, 8, 6, "AI status")
        m.menu.add(0, 6, 7, "Setup & permissions")
        m.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> send("what do you remember")
                2 -> note(speaker.nextVoice())
                3 -> note(speaker.deeper())
                4 -> note(speaker.higher())
                5 -> showHistory()
                7 -> deleteChat(ChatStore.activeId)
                8 -> Thread { val s = Ai.status(this); ui.post { note(s) } }.start()
                6 -> startActivity(Intent(this, SetupActivity::class.java))
            }
            true
        }
        m.show()
    }

    private fun circleButton(t: String, desc: String, color: Int, onClick: () -> Unit) =
        TextView(this).apply {
            text = t; textSize = 20f; gravity = Gravity.CENTER
            setTextColor(Ui.TEXT)
            contentDescription = desc
            background = Ui.round(color, dp(24).toFloat())
            setOnClickListener { onClick() }
        }

    // ---- lifecycle -----------------------------------------------------------------
    override fun onStart() {
        super.onStart()
        list.removeAllViews()
        for (m in ChatStore.all()) addBubble(m)
        ChatStore.listen(onMsg)
        ui.postDelayed({ scroll.scrollTo(0, list.height) }, 300)
    }

    override fun onStop() {
        ChatStore.unlisten(onMsg)
        stopVoice()
        super.onStop()
    }

    override fun onDestroy() {
        speaker.shutdown()
        super.onDestroy()
    }

    // ---- messages ----------------------------------------------------------------------
    private fun addBubble(m: Msg) {
        val tv = TextView(this).apply {
            text = render(m.text); textSize = 16f; setTextColor(Ui.TEXT)
            setLineSpacing(0f, 1.1f)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            maxWidth = (resources.displayMetrics.widthPixels * 0.82).toInt()
            background = Ui.bubble(if (m.fromUser) Ui.PINK else Ui.BOT,
                dp(18).toFloat(), dp(4).toFloat(), m.fromUser)
            setTextIsSelectable(true)
            if (!m.fromUser) {
                Linkify.addLinks(this, Linkify.WEB_URLS)
                setLinkTextColor(Ui.MINT)
            }
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
            gravity = if (m.fromUser) Gravity.END else Gravity.START
        }
        list.addView(tv, lp)
        if (!m.fromUser && Fmt.hasCode(m.text)) {
            list.addView(TextView(this).apply {
                text = "📋 Copy code"; textSize = 13f; setTextColor(Ui.MINT)
                contentDescription = "Copy code"
                setPadding(dp(14), dp(4), dp(14), dp(4))
                setOnClickListener {
                    getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("code", Fmt.codeOnly(m.text)))
                    Toast.makeText(this@MainActivity, "Code copied", Toast.LENGTH_SHORT).show()
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.START })
        }
        scrollDown()
    }

    /** Code blocks in monospace on a darker patch; prose cleaned of markdown. */
    private fun render(text: String): CharSequence {
        val segs = Fmt.split(text)
        if (segs.none { it.code }) return Fmt.clean(text)
        val sb = SpannableStringBuilder()
        for (s in segs) {
            val start = sb.length
            if (s.code) {
                sb.append(s.text)
                sb.setSpan(TypefaceSpan("monospace"), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(BackgroundColorSpan(0x55000000), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.append("\n")
            } else sb.append(Fmt.clean(s.text).trim()).append("\n")
        }
        return sb.trimTail()
    }

    private fun CharSequence.trimTail(): CharSequence {
        var e = length
        while (e > 0 && this[e - 1].isWhitespace()) e--
        return subSequence(0, e)
    }

    private fun note(text: String) {
        val tv = TextView(this).apply {
            this.text = text; textSize = 12f; setTextColor(Ui.MUTED)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        list.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT))
        scrollDown()
    }

    // NOT fullScroll(): it moves keyboard focus onto the newest (selectable) bubble
    private fun scrollDown() { scroll.post { scroll.scrollTo(0, list.height) } }

    private fun setStatus(s: String, color: Int = Ui.MINT) {
        status.text = "● $s"; status.setTextColor(color)
    }

    // ---- sending -----------------------------------------------------------------------
    private fun sendFromInput() {
        val t = input.text.toString()
        input.setText("")
        input.requestFocus()        // keep typing without tapping the box again
        send(t)
    }

    private fun send(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val cid = ChatStore.activeId
        ChatStore.add(Msg(true, t), cid)
        showThinking()
        Actions.handle(this, t) { reply ->
            ui.post {
                hideThinking()
                ChatStore.add(Msg(false, reply), cid)
                if (speakReplies && cid == ChatStore.activeId) speaker.speak(reply)
                if (!input.hasFocus() && !isFinishing) input.requestFocus()
            }
        }
    }

    private fun showThinking() {
        hideThinking()
        setStatus("thinking…", Ui.PINK)
        val tv = TextView(this).apply {
            text = "…"; textSize = 18f; setTextColor(Ui.MUTED)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = Ui.bubble(Ui.BOT, dp(18).toFloat(), dp(4).toFloat(), false)
        }
        list.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        thinking = tv
        scrollDown()
    }

    private fun hideThinking() {
        thinking?.let { list.removeView(it) }
        thinking = null
        if (!listening) setStatus("ready")
    }

    // ---- voice ---------------------------------------------------------------------------
    private fun toggleVoice() { if (listening) stopVoice() else startVoice() }

    private fun startVoice() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 7)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            note("Speech recognition isn't available on this phone. " +
                "Install or enable the Google app, then try again.")
            return
        }
        stopService(Intent(this, AssistantService::class.java))   // free the mic
        speaker.stop()
        try {
            val r = SpeechRecognizer.createSpeechRecognizer(this)
            recognizer = r
            r.setRecognitionListener(listener)
            r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            })
            setListening(true)
        } catch (e: Exception) {
            note("Couldn't start the microphone: ${e.message ?: e.javaClass.simpleName}")
            setListening(false)
        }
    }

    private fun stopVoice() {
        try { recognizer?.cancel(); recognizer?.destroy() } catch (e: Exception) { }
        recognizer = null
        removeLive()
        setListening(false)
    }

    private fun setListening(on: Boolean) {
        listening = on
        mic.background = Ui.round(if (on) Ui.PINK else Ui.SURFACE, dp(24).toFloat())
        mic.text = if (on) "■" else "🎙"
        if (on) setStatus("listening…", Ui.PINK) else setStatus("ready")
    }

    private fun removeLive() {
        liveBubble?.let { list.removeView(it) }
        liveBubble = null
    }

    private fun showLive(text: String) {
        val tv = liveBubble ?: TextView(this).apply {
            textSize = 16f; setTextColor(Ui.TEXT)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            maxWidth = (resources.displayMetrics.widthPixels * 0.82).toInt()
            background = Ui.bubble(Ui.PINK_DIM, dp(18).toFloat(), dp(4).toFloat(), true)
            list.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6); gravity = Gravity.END
            })
            liveBubble = this
        }
        tv.text = text
        scrollDown()
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { ui.post { setStatus("listening… speak now", Ui.PINK) } }
        override fun onPartialResults(p: Bundle?) {
            val t = p?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (!t.isNullOrBlank()) ui.post { showLive(t) }
        }
        override fun onResults(results: Bundle?) {
            val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            ui.post {
                removeLive(); setListening(false)
                try { recognizer?.destroy() } catch (e: Exception) { }
                recognizer = null
                if (t.isNullOrBlank()) note("I didn't catch that — tap 🎙 and try again.")
                else send(t)
            }
        }
        override fun onError(error: Int) {
            ui.post {
                removeLive(); setListening(false)
                try { recognizer?.destroy() } catch (e: Exception) { }
                recognizer = null
                note(when (error) {
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_NO_MATCH ->
                        "I didn't hear anything — tap 🎙 and try again."
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                        "Voice needs internet on this phone — check your connection."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        "Microphone permission is off — allow it in ⚙ setup."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The mic is busy — try again in a second."
                    SpeechRecognizer.ERROR_AUDIO -> "Audio problem — is another app using the mic?"
                    else -> "Voice error ($error) — you can still type."
                })
            }
        }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (code == 7 && res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED) startVoice()
        else if (code == 7) note("Microphone permission denied — you can still type to SURI.")
    }
}
