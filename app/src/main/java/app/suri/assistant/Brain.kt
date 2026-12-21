package app.suri.assistant

enum class Level { UP, DOWN, MUTE, MAX }

/** What the user wants. Pure data — no Android — so it is unit-tested. */
sealed class Cmd {
    data class Torch(val on: Boolean?) : Cmd()
    data class Volume(val level: Level) : Cmd()
    data class Brightness(val level: Level) : Cmd()
    object Battery : Cmd()
    object Time : Cmd()
    object Today : Cmd()
    data class Calc(val expr: String) : Cmd()
    data class Weather(val place: String?) : Cmd()
    data class OpenApp(val name: String) : Cmd()
    data class OpenUrl(val url: String) : Cmd()
    data class Dial(val target: String) : Cmd()
    data class Ask(val query: String) : Cmd()       // answer inside the chat
    data class Browse(val query: String) : Cmd()    // open Google in browser
    data class YouTube(val query: String) : Cmd()
    object Wifi : Cmd()
    object Bluetooth : Cmd()
    object Back : Cmd()
    object Home : Cmd()
    object Recents : Cmd()
    object Paste : Cmd()
    object Clipboard : Cmd()
    object Joke : Cmd()
    object Sleep : Cmd()
    data class Say(val text: String) : Cmd()
}

/** Understands English + Hinglish commands and turns them into [Cmd]. */
object Brain {
    const val HELP =
        "I can: turn the torch on/off, change volume and brightness, tell " +
            "battery, time and date, weather (\"weather in Delhi\"), do maths " +
            "(\"12 times 7\"), open apps (\"open YouTube\"), play things on " +
            "YouTube, dial a number, go back/home, and search the web " +
            "(\"who is Albert Einstein\"). Type, or tap the mic and talk."

    private val WAKE = listOf("hey suri", "ok suri", "okay suri", "hi suri",
        "hello suri", "hey siri", "hey suree", "suri", "siri", "suree",
        "shuri", "surie").sortedByDescending { it.length }

    private val EXIT = setOf("sleep", "stop listening", "go to sleep",
        "so jao", "band ho jao", "goodbye", "good night", "shut down",
        "shutdown", "bye")

    private val JOKE_WORDS = setOf("joke", "jokes", "chutkula", "funny")

    // ---- text helpers -----------------------------------------------------
    fun norm(text: String): String {
        var t = text.lowercase()
        t = t.replace(Regex("\\.(?=\\s|$)"), " ")
        t = t.replace(Regex("[^\\p{L}\\p{N} '+\\-*/().]"), " ")
        t = t.replace(Regex("\\s+"), " ").trim()
        return t.trim(' ', '.')
    }

    fun containsWake(text: String): Boolean {
        val p = " " + norm(text) + " "
        return WAKE.any { p.contains(" $it ") }
    }

    /** Text after the (first) wake phrase; unchanged if there is none. */
    fun stripWake(text: String): String {
        val t = norm(text)
        val p = " $t "
        var best = -1
        var bestLen = 0
        for (w in WAKE) {
            val i = p.indexOf(" $w ")
            if (i >= 0 && (best < 0 || i < best)) { best = i; bestLen = w.length }
        }
        if (best < 0) return t
        return p.substring(best + 1 + bestLen).trim()
    }

    /** The subject of a question: "who is albert einstein" → "albert einstein". */
    fun topic(q: String): String {
        var t = norm(q)
        val lead = Regex(
            "^(?:please |hey |tell me |can you |could you |do you know |" +
                "i want to know |about |what(?:'s| is| are| was| were) |" +
                "who(?:'s| is| are| was| were) |where(?:'s| is| was) |" +
                "when (?:is|was|did) |define |explain |meaning of |" +
                "definition of |what does |a |an |the )")
        var prev: String
        do {
            prev = t
            t = t.replace(lead, "")
        } while (t != prev)
        t = t.removeSuffix(" mean").removeSuffix(" meaning").trim()
        return if (t.isBlank()) norm(q) else t
    }

    // ---- the parser ---------------------------------------------------------
    fun parse(raw: String): Cmd {
        val t = norm(raw)
        if (t.isEmpty()) return Cmd.Say(HELP)
        val w = t.split(' ').toSet()
        fun has(vararg k: String) = k.any { it in w }
        val question = Regex("^(?:what|who|why|how|when|where|which|explain|define)\\b")
            .containsMatchIn(t)

        if (t in EXIT) return Cmd.Sleep

        // small talk
        if (t in setOf("hi", "hello", "hey", "hii", "hey there", "yo",
                "namaste", "good morning", "good afternoon", "good evening"))
            return Cmd.Say("Hello! I'm SURI 👻 — what can I do for you?")
        if (t in setOf("thanks", "thank you", "thx", "shukriya", "dhanyavad",
                "thanks a lot", "thank you so much"))
            return Cmd.Say("Anytime! 👻")
        if (t in setOf("who are you", "what are you", "your name",
                "what is your name", "what's your name", "tum kaun ho",
                "aap kaun ho", "introduce yourself"))
            return Cmd.Say("I'm SURI 👻 — your phone assistant. I control " +
                "your phone and look things up on the web.")
        if (t in setOf("help", "what can you do", "commands", "what do you do",
                "kya kar sakte ho", "what can i say"))
            return Cmd.Say(HELP)
        if (t in setOf("how are you", "how are you doing", "kaise ho",
                "how do you do"))
            return Cmd.Say("I'm doing great, thanks for asking! What can I do for you?")
        if (JOKE_WORDS.any { it in w } && t.length < 30) return Cmd.Joke

        // dial
        Regex("^(?:please )?(?:call|dial|phone|ring)\\s+(.+)$").find(t)?.let {
            return Cmd.Dial(it.groupValues[1])
        }

        // torch
        if (has("torch", "flashlight", "tourch", "torchlight") ||
            (has("flash") && has("light")) || (has("flash") && t.length <= 20)) {
            val off = has("off", "band", "bujha", "bujhao", "stop", "disable", "close")
            val on = has("on", "chalu", "jala", "jalao", "start", "enable",
                "open", "kholo", "khol")
            return Cmd.Torch(if (off) false else if (on) true else null)
        }

        // volume
        val volWord = has("volume", "awaaz", "awaz")
        val soundDir = has("sound") && has("up", "down", "increase", "decrease",
            "louder", "lower", "mute", "max", "badhao", "kam")
        if (volWord || soundDir || has("mute", "unmute", "louder", "quieter")) {
            val lvl = when {
                has("unmute") -> Level.UP
                has("mute", "silent", "silence") -> Level.MUTE
                has("max", "maximum", "full") -> Level.MAX
                has("up", "increase", "raise", "louder", "badhao", "badha",
                    "tez", "zyada", "more", "higher") -> Level.UP
                has("down", "decrease", "lower", "reduce", "kam", "low",
                    "less", "quieter", "softer") -> Level.DOWN
                else -> null
            }
            return if (lvl == null)
                Cmd.Say("Say \"volume up\", \"volume down\", \"mute\" or \"volume max\".")
            else Cmd.Volume(lvl)
        }

        // brightness
        if (has("brightness", "brighter", "dimmer") ||
            (has("screen") && has("light", "bright", "dim"))) {
            val lvl = when {
                has("max", "maximum", "full") -> Level.MAX
                has("up", "increase", "more", "badhao", "badha", "high",
                    "higher", "brighter", "raise") -> Level.UP
                has("down", "decrease", "lower", "less", "kam", "dim",
                    "dimmer", "low", "reduce") -> Level.DOWN
                else -> null
            }
            return if (lvl == null)
                Cmd.Say("Say \"brightness up\", \"brightness down\" or \"brightness full\".")
            else Cmd.Brightness(lvl)
        }

        // battery
        if (has("battery") || has("charging") ||
            (has("charge") && has("level", "percentage", "percent", "left", "phone", "my")))
            return Cmd.Battery

        // time / date
        if (Regex("^(?:please )?(?:tell me )?(?:what(?:'s| is)? )?(?:the )?" +
                "(?:current )?time(?: is it)?(?: right)?(?: now)?(?: please)?$")
                .matches(t) ||
            Regex("^time kya (?:hai|hua hai)$").matches(t) ||
            t in setOf("kitne baje hain", "kitne baje hai", "samay kya hai"))
            return Cmd.Time
        if (Regex("^(?:please )?(?:tell me )?(?:what(?:'s| is)? )?(?:the )?" +
                "(?:today'?s? )?(?:current )?(?:date|day)(?: is it)?(?: today)?" +
                "(?: please)?$").matches(t) ||
            Regex("^aaj (?:ki |kya )?(?:date|tarikh|din)(?: kya hai| hai)?$").matches(t))
            return Cmd.Today

        // weather
        if (has("weather", "mausam", "forecast") ||
            (has("temperature") && has("in", "outside", "today"))) {
            val stop = setOf("what", "whats", "what's", "is", "the", "weather",
                "like", "today", "now", "in", "at", "for", "of", "mausam",
                "kaisa", "hai", "ka", "me", "tell", "how", "it", "outside",
                "current", "forecast", "temperature", "right", "show", "give",
                "check", "please", "and", "here", "aaj", "ki", "mein", "mai",
                "kya", "hoga", "batao", "city", "near", "my", "will", "be",
                "tomorrow")
            val place = t.split(' ').filter { it !in stop }.joinToString(" ")
            return Cmd.Weather(place.ifBlank { null })
        }

        // maths
        Calc.fromSpeech(t)?.let { return Cmd.Calc(it) }

        // phone navigation
        if (t in setOf("back", "go back", "press back", "peeche jao")) return Cmd.Back
        if (t in setOf("home", "go home", "home screen", "go to home",
                "go to home screen", "go to the home screen", "app drawer"))
            return Cmd.Home
        if (t in setOf("recents", "recent", "recent apps", "show recent apps",
                "open recents", "open recent apps", "show recents"))
            return Cmd.Recents
        if (t in setOf("paste", "paste it", "paste here", "paste clipboard"))
            return Cmd.Paste
        if (has("clipboard") && !question) return Cmd.Clipboard
        if ((has("wifi") || t.contains("wi fi") || t.contains("wi-fi")) &&
            (!question || t.contains("turn"))) return Cmd.Wifi
        if (has("bluetooth") && (!question || t.contains("turn"))) return Cmd.Bluetooth

        // YouTube
        if (t.contains("youtube") || t.contains("you tube")) {
            var s = " " + t.replace(Regex("(?:on |in |from |at )?you ?tube"), " ") + " "
            val verbs = Regex("^\\s*(?:please |can you |could you )?" +
                "(?:(?:open|launch|start|kholo|play|search for|search|find|" +
                "watch|and|for|me|up|the)\\s+)+")
            s = s.replace(verbs, " ").trim()
            return if (s.isBlank() || s in setOf("open", "launch", "start", "kholo"))
                Cmd.OpenApp("youtube") else Cmd.YouTube(s)
        }

        // open an app / site
        Regex("^(?:please |can you |could you )?(?:open|launch|start|kholo|khol)\\s+" +
            "(?:the )?(.+?)(?:\\s+(?:app|application))?(?:\\s+(?:please|kar do|karo))?$")
            .find(t)?.let {
                val name = it.groupValues[1].trim()
                return if (Regex("^[a-z0-9-]+(\\.[a-z0-9-]+)+(/\\S*)?$").matches(name))
                    Cmd.OpenUrl(name) else Cmd.OpenApp(name)
            }
        Regex("^(.+?)\\s+(?:kholo|khol do|open karo)$").find(t)?.let {
            return Cmd.OpenApp(it.groupValues[1].trim())
        }

        // search
        Regex("^(?:google search|search google for|google)\\s+(.+)$").find(t)?.let {
            return Cmd.Browse(it.groupValues[1].trim())
        }
        Regex("^(?:search the web for|search the internet for|search online for|" +
            "web search|internet search|search for|look up|lookup|search|find me|" +
            "find|dhundo)\\s+(.+)$").find(t)?.let {
            val q = it.groupValues[1]
                .replace(Regex("\\s+(?:on|in) (?:the )?(?:web|internet|google)$|\\s+online$"), "")
                .trim()
            return Cmd.Ask(q)
        }

        // everything else → look it up
        return Cmd.Ask(t)
    }
}
