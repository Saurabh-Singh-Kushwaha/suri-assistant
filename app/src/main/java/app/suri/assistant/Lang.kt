package app.suri.assistant

import java.util.Random

/** Detects Hinglish vs English and picks a reply wording to match. Pure. */
object Lang {
    // Only words that are clearly Hinglish (not ambiguous English words).
    private val HI = setOf("kya", "kaun", "kaise", "kaisa", "kaisi", "kholo", "kholna",
        "karo", "kardo", "karna", "kijiye", "batao", "bataiye", "bolo", "suno", "dikhao",
        "chalu", "band", "bujhao", "jalao", "jala", "daba", "dabao", "dabado", "likho",
        "mera", "meri", "mere", "tum", "aap", "mujhe", "hum", "hai", "hain", "nahi",
        "nahin", "haan", "han", "accha", "achha", "theek", "thik", "shukriya",
        "dhanyavad", "namaste", "naam", "yaad", "rakho", "bhool", "jao", "raho",
        "upar", "upar", "neeche", "niche", "daayein", "dayen", "baayein", "bayen",
        "peeche", "aage", "abhi", "kitna", "kitni", "kitne", "kab", "kahan", "kyun",
        "kyon", "wala", "wali", "ko", "par", "pe", "se", "ka", "ki", "ke", "mein",
        "bhai", "yaar", "chutkula", "roshni", "awaaz", "awaz", "neela", "laal",
        "hara", "peela", "kala", "safed", "dhundo", "khojo", "sunao", "padho", "screen")
    // Too ambiguous alone; ignored when counting.
    private val WEAK = setOf("ko", "par", "pe", "se", "ka", "ki", "ke", "mein", "screen",
        "jao", "hum", "band", "han", "wala", "wali")

    fun isHinglish(text: String): Boolean {
        val words = Brain.norm(text).split(' ').filter { it.isNotBlank() }
        val strong = words.count { it in HI && it !in WEAK }
        return strong >= 1
    }

    private val rnd = Random()

    /** [en] and [hi] hold alternatives separated by '|'; one is chosen at random. */
    fun t(hi: Boolean, en: String, hin: String = en, r: Random = rnd): String {
        val opts = (if (hi) hin else en).split('|')
        return opts[r.nextInt(opts.size)].trim()
    }
}
