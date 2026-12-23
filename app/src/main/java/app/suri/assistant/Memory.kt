package app.suri.assistant

import org.json.JSONArray
import org.json.JSONObject

/**
 * SURI's long-term memory: facts you tell it ("remember that …") and custom
 * commands ("when I say party mode, torch on"). Pure Kotlin + org.json so it
 * is unit-tested; [persist] is where the JSON gets saved on the phone.
 */
class Memory(initial: String?, private val persist: (String) -> Unit) {
    private val facts = ArrayList<String>()
    private val aliases = LinkedHashMap<String, String>()

    init {
        try {
            val o = JSONObject(initial ?: "{}")
            o.optJSONArray("facts")?.let { a ->
                for (i in 0 until a.length()) facts.add(a.getString(i))
            }
            o.optJSONObject("aliases")?.let { m ->
                val it = m.keys()
                while (it.hasNext()) { val k = it.next(); aliases[k] = m.getString(k) }
            }
        } catch (e: Exception) { /* start empty */ }
    }

    @Synchronized fun facts(): List<String> = facts.toList()
    @Synchronized fun aliases(): Map<String, String> = LinkedHashMap(aliases)

    @Synchronized fun addFact(text: String): Boolean {
        val t = text.trim().trimEnd('.', '!')
        if (t.isEmpty() || facts.any { it.equals(t, ignoreCase = true) }) return false
        facts.add(t); save(); return true
    }

    @Synchronized fun setName(name: String) {
        facts.removeAll { it.lowercase().startsWith("my name is ") }
        facts.add("my name is $name"); save()
    }

    @Synchronized fun name(): String? =
        facts.firstOrNull { it.lowercase().startsWith("my name is ") }
            ?.substring(11)?.trim()

    @Synchronized fun addAlias(trigger: String, action: String) {
        aliases[Brain.norm(trigger)] = action.trim(); save()
    }

    /** Forget facts/commands matching [what]; "everything" clears all. */
    @Synchronized fun forget(what: String): Int {
        val w = Brain.norm(what)
        if (w in setOf("everything", "all", "sab", "sab kuch", "all of it")) {
            val n = facts.size + aliases.size
            facts.clear(); aliases.clear(); save(); return n
        }
        val toks = w.split(' ').filter { it.isNotBlank() && it !in STOP }
        var n = 0
        if (toks.isNotEmpty()) {
            val before = facts.size
            facts.removeAll { f -> toks.all { f.lowercase().contains(it) } }
            n += before - facts.size
        }
        val ak = aliases.keys.filter { it == w || (w.length >= 3 && it.contains(w)) }
        ak.forEach { aliases.remove(it) }
        n += ak.size
        if (n > 0) save()
        return n
    }

    /** Best remembered fact for a question, phrased back to the user. */
    @Synchronized fun recall(question: String): String? {
        val q = Brain.norm(question)
        val toks = q.split(' ').filter { it.isNotBlank() && it !in STOP }
        if (toks.isEmpty()) {
            return if (q == "who am i") name()?.let { "You are $it." } else null
        }
        var best: String? = null
        var bestScore = 0
        for (f in facts) {
            val fl = f.lowercase()
            val score = toks.count { fl.contains(it) }
            if (score > bestScore) { bestScore = score; best = f }
        }
        return best?.let { flip(it) }
    }

    private fun save() {
        val o = JSONObject()
        o.put("facts", JSONArray(facts))
        val m = JSONObject()
        for ((k, v) in aliases) m.put(k, v)
        o.put("aliases", m)
        persist(o.toString())
    }

    companion object {
        private val STOP = setOf("what", "whats", "what's", "is", "are", "my", "me",
            "the", "a", "an", "do", "you", "know", "remember", "about", "tell",
            "who", "am", "i", "mera", "meri", "mere", "kya", "hai", "hain", "kaun",
            "batao", "does", "did", "of", "to", "that", "this", "it", "have",
            "told", "said", "ko", "ka", "ki", "ke")

        /** "my name is Sam" → "Your name is Sam." */
        fun flip(s: String): String {
            val map = mapOf("my" to "your", "i" to "you", "i'm" to "you're",
                "me" to "you", "mine" to "yours", "am" to "are",
                "i'll" to "you'll", "i've" to "you've", "myself" to "yourself")
            val out = s.split(' ').joinToString(" ") { map[it.lowercase()] ?: it }
            return out.replaceFirstChar { it.uppercase() } + "."
        }
    }
}
