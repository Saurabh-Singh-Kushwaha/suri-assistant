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
    // understanding the user / memory
    data class Unknown(val query: String) : Cmd()
    data class Remember(val fact: String) : Cmd()
    data class SetName(val name: String) : Cmd()
    data class Forget(val what: String) : Cmd()
    object ListMemory : Cmd()
    data class Recall(val question: String) : Cmd()
    data class Teach(val trigger: String, val action: String) : Cmd()
    // screen reading / control
    data class Click(val target: String, val long: Boolean = false) : Cmd()
    data class TypeText(val text: String) : Cmd()
    /** [dir] is the direction the FINGER moves: left/right/up/down. */
    data class Swipe(val dir: String) : Cmd()
    object ReadScreen : Cmd()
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

    /** swipe X = finger goes X; scroll X = content goes X, so the finger goes the other way. */
    private fun fingerDir(verb: String, word: String): String {
        val d = when (word) {
            "upar" -> "up"; "neeche", "niche" -> "down"
            "daayein", "dayen" -> "right"; "baayein", "bayen" -> "left"
            else -> word
        }
        if (verb == "swipe") return d
        return when (d) { "down" -> "up"; "up" -> "down"; "left" -> "right"; else -> "left" }
    }

    fun isYes(raw: String) = norm(raw) in YES
    fun isNo(raw: String) = norm(raw) in NO

    // ---- the parser ---------------------------------------------------------
    private val YES = setOf("yes", "yeah", "yep", "yup", "sure", "ok", "okay",
        "haan", "han", "ha", "haa", "kar do", "karo", "search", "go ahead",
        "please do", "do it", "search it", "yes please")
    private val NO = setOf("no", "nope", "nahi", "nahin", "cancel", "dont",
        "don't", "never mind", "nevermind", "rehne do", "no thanks")

    /**
     * @param aliases  custom commands the user taught ("party mode" → "torch on")
     * @param pending  the topic SURI just offered to search for; a "yes" runs it
     */
    fun parse(raw: String, aliases: Map<String, String> = emptyMap(),
              pending: String? = null, hiIn: Boolean? = null): Cmd {
        val hi = hiIn ?: Lang.isHinglish(raw)
        // teaching needs the commas, so look at the raw text first
        val rl = raw.lowercase().trim()
        Regex("^(?:when i say|if i say|jab main kahun)\\s+(.+?)\\s*(?:,|\\bthen\\b|\\bdo\\b|\\brun\\b)\\s+(.+)$")
            .find(rl)?.let {
                val trig = norm(it.groupValues[1])
                val act = it.groupValues[2].trim().trimEnd('.', '!')
                if (trig.isNotEmpty() && act.isNotEmpty()) return Cmd.Teach(trig, act)
            }
        Regex("^teach(?: you)?[: ]+\\s*(.+?)\\s+means\\s+(.+)$").find(rl)?.let {
            return Cmd.Teach(norm(it.groupValues[1]), it.groupValues[2].trim())
        }

        val t = norm(raw)
        if (t.isEmpty()) return Cmd.Say(HELP)

        if (pending != null) {
            if (t in YES) return Cmd.Ask(pending)
            if (t in NO) return Cmd.Say("Okay, no problem.")
        }
        if (aliases.isNotEmpty()) aliases[t]?.let { return parse(it) }
        val w = t.split(' ').toSet()
        fun has(vararg k: String) = k.any { it in w }
        val question = Regex("^(?:what|who|why|how|when|where|which|explain|define)\\b")
            .containsMatchIn(t)

        if (t in EXIT) return Cmd.Sleep

        // small talk
        if (t in setOf("hi", "hello", "hey", "hii", "hey there", "yo",
                "namaste", "good morning", "good afternoon", "good evening"))
            return Cmd.Say(Lang.t(hi, "Hello! I'm SURI 👻 — what can I do for you?|Hey there! SURI here 👻 — what do you need?|Hi! Ready when you are.", "Namaste! Main SURI hoon 👻 — bataiye, kya karun?|Haan boliye! SURI haazir hai 👻|Hello! Kya kaam hai?"))
        if (t in setOf("thanks", "thank you", "thx", "shukriya", "dhanyavad",
                "thanks a lot", "thank you so much"))
            return Cmd.Say(Lang.t(hi, "Anytime! 👻|You're welcome!|Happy to help!", "Koi baat nahi! 👻|Aapka swagat hai!|Kabhi bhi bolo!"))
        if (t in setOf("who are you", "what are you", "your name",
                "what is your name", "what's your name", "tum kaun ho",
                "aap kaun ho", "introduce yourself"))
            return Cmd.Say(Lang.t(hi, "I'm SURI 👻 — your phone assistant. I control " +
                "your phone and look things up on the web.", "Main SURI hoon 👻 — aapka phone assistant. " +
                "Phone chalata hoon aur zarurat par web par dhundta hoon."))
        if (t in setOf("help", "what can you do", "commands", "what do you do",
                "kya kar sakte ho", "what can i say"))
            return Cmd.Say(HELP)
        if (t in setOf("how are you", "how are you doing", "kaise ho",
                "how do you do"))
            return Cmd.Say(Lang.t(hi, "I'm doing great, thanks for asking! What can I do for you?|All good here! What shall we do?", "Main badhiya hoon, shukriya! Aap bataiye, kya karun?|Ekdum mast! Bolo, kya karna hai?"))
        if (JOKE_WORDS.any { it in w } && t.length < 30) return Cmd.Joke

        // memory: teach SURI things about you
        Regex("^(?:my name is|call me|mera naam)\\s+(?!kya\\b|kaun\\b|what\\b)(.+?)(?:\\s+hai)?$").find(t)?.let {
            val n = it.groupValues[1].trim().split(' ')
                .joinToString(" ") { x -> x.replaceFirstChar { c -> c.uppercase() } }
            return Cmd.SetName(n)
        }
        Regex("^(?:please )?(?:remember|yaad rakho|yaad rakhna|note down)" +
            "(?: that| this| ki)?\\s+(.+)$").find(t)?.let {
            return Cmd.Remember(it.groupValues[1].trim())
        }
        Regex("^(?:forget|bhool jao|bhul jao)(?: about| the command| that)?\\s+(.+)$")
            .find(t)?.let { return Cmd.Forget(it.groupValues[1].trim()) }
        if (t in setOf("what do you remember", "what do you know about me",
                "what have i told you", "show memory", "show my memory",
                "what do you remember about me", "what do you know"))
            return Cmd.ListMemory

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
        if (has("brightness", "brighter", "dimmer", "roshni") ||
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
            t in setOf("kitne baje hain", "kitne baje hai", "samay kya hai",
                "time batao", "samay batao", "abhi time kya hai", "abhi kitne baje hain"))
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

        // recall what the user told us earlier
        if (t == "who am i" ||
            ((has("my", "mera", "meri", "mere")) &&
                (question || t.startsWith("do you remember") ||
                    t.startsWith("tell me") || has("kya", "kaun"))))
            return Cmd.Recall(t)

        // screen reading / control
        if (Regex("^(?:what(?:'s|s| is)? (?:is )?(?:on )?(?:the |my )?screen|read (?:the |my )?screen|" +
                "what do you see|(?:the |my )?screen (?:par|pe) kya hai|screen padho|screen batao)$")
                .containsMatchIn(t) || t == "read screen" || t == "whats on screen")
            return Cmd.ReadScreen
        Regex("^(?:please )?(swipe|scroll)\\s+(left|right|up|down|upar|neeche|niche|daayein|dayen|baayein|bayen)(?: karo| kar do)?$")
            .find(t)?.let { return Cmd.Swipe(fingerDir(it.groupValues[1], it.groupValues[2])) }
        Regex("^(left|right|up|down|upar|neeche|niche|daayein|dayen|baayein|bayen)\\s+(swipe|scroll)(?: karo| kar do)?$")
            .find(t)?.let { return Cmd.Swipe(fingerDir(it.groupValues[2], it.groupValues[1])) }
        Regex("^(swipe|scroll)\\s+(?:karo|kar do)\\s*(left|right|up|down|upar|neeche)?$").find(t)?.let {
            if (it.groupValues[2].isNotEmpty())
                return Cmd.Swipe(fingerDir(it.groupValues[1], it.groupValues[2]))
        }
        Regex("^(?:please )?(?:type|likho)\\s+(.+)$", RegexOption.IGNORE_CASE).find(raw.trim())?.let {
            val x = it.groupValues[1].trim()
            if (x.isNotEmpty()) return Cmd.TypeText(x)
        }
        Regex("^(?:please )?(long press|long tap|long click|press and hold|hold)\\s+(?:on )?(.+)$").find(t)?.let {
            return Cmd.Click(it.groupValues[2], true)
        }
        Regex("^(?:please )?(?:click|tap|press|select|choose|hit|touch)\\s+(?:on )?(.+)$").find(t)?.let {
            val x = it.groupValues[1].trim()
            when (x) {
                "back", "the back button", "back button" -> return Cmd.Back
                "home", "the home button", "home button" -> return Cmd.Home
                "recents", "recent apps" -> return Cmd.Recents
            }
            return Cmd.Click(x)
        }
        Regex("^(.+?)\\s+(?:ko\\s+)?(?:dabao|daba do|dabado|dabayein|click karo|tap karo|press karo|click kar do|tap kar do)$")
            .find(t)?.let { return Cmd.Click(it.groupValues[1].trim()) }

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

        Regex("^(.+?)\\s+(?:search karo|search kar do|dhundo|dhoondo)$").find(t)?.let {
            return Cmd.Ask(it.groupValues[1].trim())
        }

        // not understood: SURI will offer to search instead of guessing
        return Cmd.Unknown(topic(t))
    }
}
