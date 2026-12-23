package app.suri.assistant

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Runs a [Cmd] on the phone and returns the sentence SURI should reply. */
object Actions {
    private val pool = Executors.newSingleThreadExecutor()

    /** Topic SURI just offered to search for; a following "yes" runs it. */
    @Volatile private var pending: String? = null

    /** Understand [text], run it, return what was understood and the reply. */
    fun process(ctx: Context, text: String): Pair<Cmd, String> {
        val app = ctx.applicationContext
        val mem = MemStore.get(app)
        // language follows the user: Hinglish in -> Hinglish out (sticky for short replies)
        if (Lang.isHinglish(text)) hi = true
        else if (text.trim().split(Regex("\\s+")).size >= 3) hi = false
        // a sensitive tap is waiting for yes / no
        val pa = pendingAct
        if (pa != null) {
            pendingAct = null
            if (Brain.isYes(text)) { val r = runPendingAct(pa); return Cmd.Say(r) to r }
            if (Brain.isNo(text)) {
                val r = L("Okay, I won't tap it.|Cancelled — nothing was tapped.",
                    "Theek hai, nahi dabaunga.|Cancel kar diya — kuch nahi dabaya.")
                return Cmd.Say(r) to r
            }
        }
        val pc = pendingClick
        if (pc != null) {
            pendingClick = null
            if (Brain.isYes(text)) {
                val r = try { doClick(pc.first, pc.second) } catch (e: Throwable) { fail(e) }
                return Cmd.Say(r) to r
            }
            if (Brain.isNo(text)) {
                val r = L("Okay, I won't tap it.|Cancelled — nothing was tapped.",
                    "Theek hai, nahi dabaunga.|Cancel kar diya — kuch nahi dabaya.")
                return Cmd.Say(r) to r
            }
        }
        val cmd = Brain.parse(text, mem.aliases(), pending, hi)
        // The AI brain handles everything except short, exact device commands
        // (instant and work offline). Offline / no AI -> fall through quietly.
        if (!isQuick(cmd, text) && Ai.configured()) {
            val r = agent(app, text, mem)
            if (r != null) { pending = null; return r }
        }
        pending = if (cmd is Cmd.Unknown) cmd.query else null
        return cmd to run(app, cmd)
    }

    /** Exact short device commands stay instant and offline-capable. */
    private fun isQuick(cmd: Cmd, text: String): Boolean {
        if (text.trim().split(Regex("\\s+")).size > 5) return false
        return when (cmd) {
            is Cmd.Say, is Cmd.Unknown, is Cmd.Ask, Cmd.Joke, is Cmd.Click, is Cmd.TypeText,
            is Cmd.Swipe, Cmd.ReadScreen, is Cmd.Recall -> false
            else -> true
        }
    }

    // ---- the AI agent: talk, look at the screen, act, look again --------------------
    private const val MAX_STEPS = 8
    @Volatile private var lastSnap: AssistantAccessibilityService.Snap? = null
    @Volatile private var pendingAct: Pair<Act, AssistantAccessibilityService.Snap>? = null

    private fun history(current: String): List<Pair<Boolean, String>> {
        val all = ChatStore.all().toMutableList()
        if (all.isNotEmpty() && all.last().fromUser && all.last().text.trim() == current.trim())
            all.removeAt(all.size - 1)
        return all.takeLast(16).map { it.fromUser to it.text }
    }

    /** Returns null when the AI can't be used right now (offline etc.). */
    private fun agent(app: Context, text: String, mem: Memory): Pair<Cmd, String>? {
        val system = Llm.systemPrompt(mem.name(), mem.facts(), hi, ChatStore.digest(),
            AssistantAccessibilityService.instance != null)
        val msgs = ArrayList(history(text))
        msgs.add(true to text)
        val said = ArrayList<String>()
        var lastCmd: Cmd = Cmd.Say("")
        for (step in 0 until MAX_STEPS) {
            val r = Ai.chat(app, system, msgs)
            if (r !is Ai.Result.Ok) {
                if (step == 0) return null
                said.add(L("(I lost my connection halfway — tell me to carry on.)",
                    "(Beech me connection chala gaya — bolo to aage badhaun.)"))
                break
            }
            val turn = Llm.parseTurn(r.text)
            turn.remember?.let { mem.addFact(it) }
            if (turn.say.isNotBlank()) said.add(turn.say)
            val act = turn.act ?: break
            msgs.add(false to r.text)
            val obs = doAct(app, act, mem)
            if (act.tool == "phone" || act.tool == "open_app") lastCmd = Cmd.Say("")
            if (obs.stop) { said.add(obs.text); break }
            val continues = turn.more || act.tool == "look" || act.tool == "search"
            if (!continues) {
                if (turn.say.isBlank() && obs.text.isNotBlank() && act.tool != "tap" && act.tool != "type")
                    said.add(obs.text)
                break
            }
            var feedback = "RESULT: ${obs.text}"
            if (act.tool in SCREEN_CHANGING) feedback += "\n" + describeScreen(app)
            msgs.add(true to feedback)
            if (step == MAX_STEPS - 1)
                said.add(L("(I stopped after $MAX_STEPS steps — ask me to continue if needed.)",
                    "($MAX_STEPS step ke baad ruk gaya — zarurat ho to continue bolo.)"))
        }
        val reply = said.joinToString("\n\n").trim().ifBlank { L("Done.", "Ho gaya.") }
        return lastCmd to reply
    }

    private val SCREEN_CHANGING = setOf("tap", "long_press", "type", "swipe", "scroll",
        "back", "home", "recents", "open_app")

    private class ActResult(val text: String, val stop: Boolean = false)

    private fun describeScreen(app: Context): String {
        val svc = AssistantAccessibilityService.instance
            ?: return "SCREEN: accessibility is off, so I can't see the screen."
        Thread.sleep(800)
        leaveSuri(svc)
        val snap = svc.snapshot() ?: return "SCREEN: unreadable (this app blocks screen reading)."
        if (snap.pkg == svc.packageName)
            return "SCREEN: only the SURI chat is visible — ask the user to open the app they mean."
        lastSnap = snap
        return "SCREEN (${snap.pkg}):\n" + ScreenLogic.describe(snap.elems, snap.w, snap.h)
    }

    private fun doAct(app: Context, act: Act, mem: Memory): ActResult {
        try {
            when (act.tool) {
                "look" -> return ActResult(describeScreen(app))
                "search" -> return ActResult(Web.search(act.query ?: return ActResult("no query")).take(2500))
                "phone" -> {
                    val c = Brain.parse(act.cmd ?: return ActResult("no command"), mem.aliases(), null, hi)
                    if (c is Cmd.Unknown || c is Cmd.Sleep || c is Cmd.Say)
                        return ActResult("that phone command isn't supported")
                    return ActResult(run(app, c))
                }
                "open_app" -> {
                    val r = openApp(app, act.name ?: return ActResult("no app name"))
                    Thread.sleep(1500)
                    return ActResult(r)
                }
            }
            val svc = AssistantAccessibilityService.instance
                ?: return ActResult(L("I need Accessibility turned on for that — Settings > Accessibility > SURI.",
                    "Iske liye Accessibility on karni hogi — Settings > Accessibility > SURI."), true)
            when (act.tool) {
                "back" -> { svc.performGlobalAction(AssistantAccessibilityService.BACK); Thread.sleep(700); return ActResult("went back") }
                "home" -> { svc.performGlobalAction(AssistantAccessibilityService.HOME); Thread.sleep(700); return ActResult("went home") }
                "recents" -> { svc.performGlobalAction(AssistantAccessibilityService.RECENTS); Thread.sleep(700); return ActResult("opened recents") }
                "swipe", "scroll" -> {
                    leaveSuri(svc)
                    val d = act.dir ?: return ActResult("no direction")
                    val finger = if (act.tool == "swipe") d else when (d) {
                        "down" -> "up"; "up" -> "down"; "left" -> "right"; else -> "left" }
                    val ok = svc.swipe(finger)
                    Thread.sleep(500)
                    return ActResult(if (ok) "${act.tool} ${d} done" else "the gesture didn't go through")
                }
                "tap", "long_press" -> {
                    val snap = lastSnap ?: return ActResult("look at the screen first")
                    val e = act.id?.let { snap.elems.getOrNull(it) }
                        ?: return ActResult("there is no element with that id; look again")
                    val label = e.label.ifBlank { "that button" }
                    if (confirmTaps(app) && ScreenLogic.isSensitive(label)) {
                        pendingAct = act to snap
                        return ActResult(L("That looks like “$label”. Should I really tap it? Say yes or no.",
                            "Yeh “$label” lag raha hai. Pakka dabau? Haan ya na bolo."), true)
                    }
                    val ok = svc.tap(snap, e, act.tool == "long_press")
                    Thread.sleep(600)
                    return ActResult(if (ok) "tapped \"$label\"" else "the tap on \"$label\" didn't go through")
                }
                "type" -> {
                    val t = act.text ?: return ActResult("no text")
                    val snap = lastSnap
                    val e = act.id?.let { snap?.elems?.getOrNull(it) }
                    val ok = if (e != null && snap != null) svc.typeAt(snap, e, t) else svc.typeText(t)
                    Thread.sleep(300)
                    return ActResult(if (ok) "typed the text" else "I couldn't find a text box to type in")
                }
            }
            return ActResult("unknown tool ${act.tool}")
        } catch (e: Throwable) {
            return ActResult("error: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** After a "yes" to a sensitive tap requested by the AI. */
    private fun runPendingAct(pa: Pair<Act, AssistantAccessibilityService.Snap>): String {
        val svc = AssistantAccessibilityService.instance
            ?: return L("Accessibility is off.", "Accessibility off hai.")
        val e = pa.first.id?.let { pa.second.elems.getOrNull(it) }
            ?: return L("That button is gone.", "Wo button ab nahi hai.")
        val ok = svc.tap(pa.second, e, pa.first.tool == "long_press")
        return if (ok) L("Done — tapped “${e.label}”.|Tapped “${e.label}”.", "Ho gaya — “${e.label}” dab diya.")
        else L("The tap didn't go through.", "Tap nahi ho paya.")
    }

    @Volatile private var hi = false
    /** Sensitive tap waiting for a yes: (what to tap, long press?) */
    @Volatile private var pendingClick: Pair<Target, Boolean>? = null
    private fun L(en: String, hin: String = en) = Lang.t(hi, en, hin)
    private fun fail(e: Throwable) = L("That didn't work: ${e.message ?: e.javaClass.simpleName}",
        "Yeh nahi ho paya: ${e.message ?: e.javaClass.simpleName}")

    fun confirmTaps(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences("suri_settings", Context.MODE_PRIVATE)
            .getBoolean("confirm_taps", true)


    /** Parse + run off the main thread; [done] is called on a worker thread. */
    fun handle(ctx: Context, text: String, done: (String) -> Unit) {
        pool.execute {
            val reply = try {
                process(ctx, text).second
            } catch (e: Throwable) {
                "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
            }
            done(reply)
        }
    }

    fun resetConversation() { pending = null; pendingClick = null; pendingAct = null; lastSnap = null }

    fun run(ctx: Context, cmd: Cmd): String = try {
        exec(ctx, cmd)
    } catch (e: SecurityException) {
        L("Android blocked that — a permission is missing (open ⚙ to check).",
            "Android ne rok diya — koi permission baaki hai (⚙ me check karo).")
    } catch (e: Exception) {
        fail(e)
    }

    private fun exec(ctx: Context, cmd: Cmd): String = when (cmd) {
        is Cmd.Say -> cmd.text
        is Cmd.Click -> clickCmd(ctx, cmd)
        is Cmd.TypeText -> screenOr {
            if (it.typeText(cmd.text)) L("Typed it.|Done, typed.", "Likh diya.|Type kar diya.")
            else L("I couldn't find a text box to type in.", "Type karne ke liye text box nahi mila.")
        }
        is Cmd.Swipe -> screenOr { svc ->
            leaveSuri(svc)
            if (svc.swipe(cmd.dir)) L("Swiped ${cmd.dir}.|Done.", "Swipe kar diya (${cmd.dir}).|Ho gaya.")
            else L("The swipe didn't go through.", "Swipe nahi ho paya.")
        }
        Cmd.ReadScreen -> screenOr { svc -> readScreen(svc) }
        is Cmd.Torch -> torch(ctx, cmd.on)
        is Cmd.Volume -> volume(ctx, cmd.level)
        is Cmd.Brightness -> brightness(ctx, cmd.level)
        Cmd.Battery -> battery(ctx)
        Cmd.Time -> "It's " + SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date()) + "."
        Cmd.Today -> "Today is " +
            SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(Date()) + "."
        is Cmd.Calc -> {
            val v = Calc.eval(cmd.expr)
            if (v == null) "I couldn't work that out."
            else "${cmd.expr.replace("*", " × ").replace("/", " ÷ ")} = ${Calc.format(v)}"
        }
        is Cmd.Weather ->
            if (cmd.place == null) "Which city? Try \"weather in Delhi\"."
            else Web.weather(cmd.place)
        is Cmd.Ask -> Web.search(cmd.query)
        is Cmd.Unknown ->
            L("I don't have an answer for that yet. Want me to search the web for “${cmd.query}”? Say yes — or teach me with “remember that …”.",
                "Iska jawab mere paas abhi nahi hai. Kya main web par “${cmd.query}” search karun? Haan bolo — ya mujhe sikhao: “remember that …”.")
        is Cmd.Remember ->
            if (MemStore.get(ctx).addFact(cmd.fact)) L("Got it — I'll remember: “${cmd.fact}”.|Noted! I'll remember: “${cmd.fact}”.", "Samajh gaya — yaad rakhunga: “${cmd.fact}”.|Theek hai, yaad rakh liya: “${cmd.fact}”.")
            else L("I already know that.", "Yeh to mujhe pehle se pata hai.")
        is Cmd.SetName -> {
            MemStore.get(ctx).setName(cmd.name)
            L("Nice to meet you, ${cmd.name}! 👻|Great to meet you, ${cmd.name}! 👻", "Aapse milke achha laga, ${cmd.name}! 👻|Namaste ${cmd.name}! Ab yaad rahega. 👻")
        }
        is Cmd.Forget -> {
            val n = MemStore.get(ctx).forget(cmd.what)
            if (n > 0) L("Done — I forgot $n thing${if (n == 1) "" else "s"}.", "Ho gaya — maine $n cheez bhula di.")
            else L("I don't have anything like that.", "Aisa kuch mere paas nahi hai.")
        }
        Cmd.ListMemory -> {
            val m = MemStore.get(ctx)
            val f = m.facts()
            val a = m.aliases()
            if (f.isEmpty() && a.isEmpty())
                "I don't remember anything yet. Tell me: “remember that I like cricket”."
            else buildString {
                if (f.isNotEmpty()) {
                    append("I remember:")
                    f.forEachIndexed { i, x -> append("\n${i + 1}. $x") }
                }
                if (a.isNotEmpty()) {
                    if (isNotEmpty()) append("\n\n")
                    append("Your custom commands:")
                    a.forEach { (k, v) -> append("\n• “$k” → $v") }
                }
            }
        }
        is Cmd.Recall ->
            MemStore.get(ctx).recall(cmd.question)
                ?: "I don't know that yet. Tell me with “remember that …”."
        is Cmd.Teach -> {
            MemStore.get(ctx).addAlias(cmd.trigger, cmd.action)
            "Okay — when you say “${cmd.trigger}”, I'll do “${cmd.action}”."
        }
        is Cmd.Browse -> {
            open(ctx, Uri.parse("https://www.google.com/search?q=" + Uri.encode(cmd.query)))
            "Opening Google for \"${cmd.query}\"."
        }
        is Cmd.YouTube -> {
            open(ctx, Uri.parse("https://www.youtube.com/results?search_query=" +
                Uri.encode(cmd.query)))
            "Searching YouTube for \"${cmd.query}\"."
        }
        is Cmd.OpenUrl -> {
            open(ctx, Uri.parse("https://" + cmd.url))
            "Opening ${cmd.url}."
        }
        is Cmd.OpenApp -> openApp(ctx, cmd.name)
        is Cmd.Dial -> dial(ctx, cmd.target)
        Cmd.Wifi -> panel(ctx, "android.settings.panel.action.INTERNET_CONNECTIVITY",
            Settings.ACTION_WIFI_SETTINGS,
            "Android doesn't let apps flip Wi-Fi directly, so I opened the panel — one tap.")
        Cmd.Bluetooth -> {
            launch(ctx, Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            "Opened Bluetooth settings — toggle it there."
        }
        Cmd.Back -> global(AssistantAccessibilityService.BACK, L("Went back.|Back.", "Peeche aa gaya.|Back kar diya."))
        Cmd.Home -> global(AssistantAccessibilityService.HOME, L("Home.|Going home.", "Home par aa gaya.|Home."))
        Cmd.Recents -> global(AssistantAccessibilityService.RECENTS, "Recent apps.")
        Cmd.Paste ->
            if (AssistantAccessibilityService.pasteIntoFocused()) "Pasted."
            else "I couldn't find a focused text field (and accessibility must be on in ⚙)."
        Cmd.Clipboard -> clipboard(ctx)
        Cmd.Joke -> JOKES.random()
        Cmd.Sleep -> {
            ctx.stopService(Intent(ctx, AssistantService::class.java))
            "Okay, hands-free mode is off. 👻"
        }
    }

    private val JOKES = listOf(
        "Why don't ghosts lie? Because you can see right through them. 👻",
        "I told my phone a joke… it didn't laugh, but its battery dropped 5%.",
        "Why did the smartphone go to therapy? Too many unresolved notifications.",
        "What's a ghost's favourite fruit? Boo-berries. 👻")

    // ---- torch ------------------------------------------------------------------
    @Volatile private var torchOn = false
    private var torchWatching = false

    private fun torch(ctx: Context, want: Boolean?): String {
        val cm = ctx.getSystemService(CameraManager::class.java)
            ?: return "This phone has no camera service, so no torch."
        if (!torchWatching) {
            torchWatching = true
            cm.registerTorchCallback(object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    torchOn = enabled
                }
            }, Handler(Looper.getMainLooper()))
        }
        var id: String? = null
        for (cid in cm.cameraIdList) {
            val ch = cm.getCameraCharacteristics(cid)
            if (ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true) {
                if (ch.get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK) { id = cid; break }
                if (id == null) id = cid
            }
        }
        if (id == null) return "I can't find a flash on this phone."
        val target = want ?: !torchOn
        cm.setTorchMode(id, target)
        torchOn = target
        return if (target) L("Torch on. 🔦|Torch on — let there be light! 🔦", "Torch on kar di. 🔦|Torch on ho gayi — ujala! 🔦") else L("Torch off.|Torch off — back to the dark.", "Torch off kar di.|Torch band ho gayi.")
    }

    // ---- volume / brightness ---------------------------------------------------
    private fun volume(ctx: Context, level: Level): String {
        val am = ctx.getSystemService(AudioManager::class.java)
        val s = AudioManager.STREAM_MUSIC
        val max = am.getStreamMaxVolume(s)
        when (level) {
            Level.MUTE -> am.adjustStreamVolume(s, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
            Level.MAX -> {
                am.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, 0)
                am.setStreamVolume(s, max, AudioManager.FLAG_SHOW_UI)
            }
            Level.UP -> am.adjustStreamVolume(s, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            Level.DOWN -> am.adjustStreamVolume(s, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
        }
        return if (level == Level.MUTE) L("Muted.", "Mute kar diya.")
        else L("Volume ${am.getStreamVolume(s)} of $max.", "Volume ${am.getStreamVolume(s)} / $max ho gaya.")
    }

    private fun brightness(ctx: Context, level: Level): String {
        if (!Settings.System.canWrite(ctx))
            return "I need the \"Modify system settings\" permission — open ⚙ and allow it."
        val cr = ctx.contentResolver
        val cur = try { Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS) }
        catch (e: Exception) { 128 }
        val want = when (level) {
            Level.MAX -> 255
            Level.UP -> minOf(255, cur + 50)
            else -> maxOf(5, cur - 50)
        }
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, want)
        return "Brightness ${want * 100 / 255}%."
    }

    // ---- info -------------------------------------------------------------------
    private fun battery(ctx: Context): String {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return "I couldn't read the battery."
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / scale
        val state = when (i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "charging"
            BatteryManager.BATTERY_STATUS_FULL -> "full"
            else -> "not charging"
        }
        return L("Battery is at $pct%, $state.|Your battery is at $pct% and $state.", "Battery $pct% hai, $state.|Abhi battery $pct% hai ($state).")
    }

    private fun clipboard(ctx: Context): String {
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        val clip = cm.primaryClip
        val text = if (clip != null && clip.itemCount > 0)
            clip.getItemAt(0)?.coerceToText(ctx)?.toString() else null
        return if (text.isNullOrBlank())
            "The clipboard is empty (or Android hid it because SURI isn't on screen)."
        else "Clipboard: " + text.take(300)
    }

    // ---- launching things ------------------------------------------------------
    private fun launch(ctx: Context, i: Intent) {
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun open(ctx: Context, uri: Uri) = launch(ctx, Intent(Intent.ACTION_VIEW, uri))

    private fun panel(ctx: Context, panelAction: String, fallback: String, msg: String): String {
        if (Build.VERSION.SDK_INT >= 29) launch(ctx, Intent(panelAction))
        else launch(ctx, Intent(fallback))
        return msg
    }

    private val ALIASES = mapOf("yt" to "youtube", "insta" to "instagram",
        "whats app" to "whatsapp", "play store" to "play store",
        "google maps" to "maps", "map" to "maps", "message" to "messages",
        "sms" to "messages", "gallery" to "photos")

    private fun openApp(ctx: Context, nameIn: String): String {
        val pm = ctx.packageManager
        val q = (ALIASES[nameIn.lowercase().trim()] ?: nameIn).lowercase().trim()
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(main, 0).map {
            it.loadLabel(pm).toString() to it.activityInfo.packageName
        }
        val hit = apps.firstOrNull { it.first.lowercase() == q }
            ?: apps.firstOrNull { it.first.lowercase().startsWith(q) }
            ?: apps.firstOrNull { it.first.lowercase().contains(q) }
            ?: apps.firstOrNull { q.length >= 4 && q.contains(it.first.lowercase()) && it.first.length >= 4 }
        if (hit == null) return "I couldn't find an app called \"$nameIn\" on this phone."
        val intent = pm.getLaunchIntentForPackage(hit.second)
            ?: return "I found ${hit.first} but couldn't launch it."
        launch(ctx, intent)
        return L("Opening ${hit.first}.|Sure — opening ${hit.first}.", "${hit.first} khol raha hoon.|Ye lo, ${hit.first} khul gaya.")
    }

    private fun dial(ctx: Context, target: String): String {
        val num = target.filter { it.isDigit() || it == '+' }
        if (num.length < 3) return "Tell me the phone number to dial, like \"call 98765 43210\"."
        launch(ctx, Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(num))))
        return "Dialer opened with $num — press the green button to call."
    }

    private fun global(action: Int, ok: String) =
        if (AssistantAccessibilityService.performGlobal(action)) ok
        else "That needs the accessibility service — turn it on in ⚙ setup."

    // ---- screen reading / control (accessibility) ----------------------------------
    private fun screenOr(f: (AssistantAccessibilityService) -> String): String {
        val svc = AssistantAccessibilityService.instance
            ?: return L("I need the accessibility service for that — turn it on in ⚙ setup.",
                "Iske liye accessibility service chahiye — ⚙ setup me on karo.")
        return f(svc)
    }

    /** If SURI is the app on screen, step back to whatever was behind it. */
    private fun leaveSuri(svc: AssistantAccessibilityService) {
        // first Back may only close the keyboard, so retry until SURI is really gone
        repeat(3) {
            if (!svc.suriInFront()) return
            svc.performGlobalAction(AssistantAccessibilityService.BACK)
            Thread.sleep(1000)
        }
    }

    private fun clickCmd(ctx: Context, cmd: Cmd.Click): String = screenOr { svc ->
        val tg = ScreenLogic.parseTarget(cmd.target)
        leaveSuri(svc)
        val snap = svc.snapshot()
            ?: return@screenOr L("I can't read this screen (some apps block it).",
                "Yeh screen padh nahi pa raha (kuch apps rokte hain).")
        if (snap.pkg == svc.packageName) return@screenOr ownScreen()
        val colorOf: (Elem) -> String? =
            if (tg.color != null) (svc.colorLookup(snap) ?: { _ -> tg.color }) else { _ -> null }
        when (val p = ScreenLogic.resolve(snap.elems, tg, snap.w, snap.h, colorOf)) {
            is Pick.NotFound -> L(p.reason, "Mujhe screen par “${cmd.target}” nahi dikha.")
            is Pick.Found -> {
                val label = p.elem.label.ifBlank { cmd.target }
                if (confirmTaps(ctx) && ScreenLogic.isSensitive(label)) {
                    pendingClick = tg to cmd.long
                    L("That looks like “$label”. Should I really tap it? Say yes or no.",
                        "Yeh “$label” lag raha hai. Pakka dabau? Haan ya na bolo.")
                } else tapFound(svc, snap, p.elem, label, cmd.long)
            }
        }
    }

    /** After a "yes": look again and tap (the screen may have changed). */
    private fun doClick(tg: Target, long: Boolean): String = screenOr { svc ->
        leaveSuri(svc)
        val snap = svc.snapshot() ?: return@screenOr L("I can't read this screen.", "Screen padh nahi pa raha.")
        if (snap.pkg == svc.packageName) return@screenOr ownScreen()
        val colorOf: (Elem) -> String? =
            if (tg.color != null) (svc.colorLookup(snap) ?: { _ -> tg.color }) else { _ -> null }
        when (val p = ScreenLogic.resolve(snap.elems, tg, snap.w, snap.h, colorOf)) {
            is Pick.NotFound -> p.reason
            is Pick.Found -> tapFound(svc, snap, p.elem, p.elem.label.ifBlank { tg.text }, long)
        }
    }

    private fun tapFound(svc: AssistantAccessibilityService,
                         snap: AssistantAccessibilityService.Snap,
                         e: Elem, label: String, long: Boolean): String =
        if (svc.tap(snap, e, long))
            L(if (long) "Long-pressed “$label”.|Held “$label”." else "Tapped “$label”.|Clicked “$label”.|Done — “$label” pressed.",
                if (long) "“$label” ko dabaye rakha.|“$label” long press kar diya." else "“$label” daba diya.|“$label” par tap kar diya.|Ho gaya — “$label” dab gaya.")
        else L("I found “$label” but the tap didn't go through.", "“$label” mila par tap nahi ho paya.")

    private fun ownScreen() = L(
        "I'm the one on screen right now — open the app you want me to use, then ask again.",
        "Abhi mera hi screen khula hai — jis app me kaam karna hai use kholo, phir bolo.")

    private fun readScreen(svc: AssistantAccessibilityService): String {
        leaveSuri(svc)
        val snap = svc.snapshot()
            ?: return L("I can't read this screen (some apps block it).", "Yeh screen padh nahi pa raha.")
        if (snap.pkg == svc.packageName) return ownScreen()
        val labels = snap.elems.map { it.label }
            .filter { it.isNotBlank() && !it.contains("container") && !it.contains("app bar") }.distinct()
        if (labels.isEmpty()) return L("I can see the screen but nothing with text on it.",
            "Screen dikh rahi hai par koi text nahi hai.")
        val shown = labels.take(14)
        return L("I can see:", "Screen par yeh dikh raha hai:") + " " + shown.joinToString(", ") +
            (if (labels.size > shown.size) " … and ${labels.size - shown.size} more." else ".")
    }
}
