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
        val cmd = Brain.parse(text, mem.aliases(), pending)
        pending = if (cmd is Cmd.Unknown) cmd.query else null
        return cmd to run(app, cmd)
    }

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

    fun resetConversation() { pending = null }

    fun run(ctx: Context, cmd: Cmd): String = try {
        exec(ctx, cmd)
    } catch (e: SecurityException) {
        "Android blocked that — a permission is missing (open ⚙ to check)."
    } catch (e: Exception) {
        "That didn't work: ${e.message ?: e.javaClass.simpleName}"
    }

    private fun exec(ctx: Context, cmd: Cmd): String = when (cmd) {
        is Cmd.Say -> cmd.text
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
            "I don't have an answer for that yet. Want me to search the web for " +
                "“${cmd.query}”? Say yes — or teach me with “remember that …”."
        is Cmd.Remember ->
            if (MemStore.get(ctx).addFact(cmd.fact)) "Got it — I'll remember: “${cmd.fact}”."
            else "I already know that."
        is Cmd.SetName -> {
            MemStore.get(ctx).setName(cmd.name)
            "Nice to meet you, ${cmd.name}! 👻"
        }
        is Cmd.Forget -> {
            val n = MemStore.get(ctx).forget(cmd.what)
            if (n > 0) "Done — I forgot $n thing${if (n == 1) "" else "s"}."
            else "I don't have anything like that."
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
        Cmd.Back -> global(AssistantAccessibilityService.BACK, "Went back.")
        Cmd.Home -> global(AssistantAccessibilityService.HOME, "Home.")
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
        return if (target) "Torch on. 🔦" else "Torch off."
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
        return if (level == Level.MUTE) "Muted."
        else "Volume ${am.getStreamVolume(s)} of $max."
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
        return "Battery is at $pct%, $state."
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
        return "Opening ${hit.first}."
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
}
