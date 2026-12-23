package app.suri.assistant

/** Splits a reply into prose and ``` code blocks (pure, unit-tested). */
object Fmt {
    data class Seg(val code: Boolean, val text: String, val lang: String = "")

    fun split(text: String): List<Seg> {
        val out = ArrayList<Seg>()
        val re = Regex("```([A-Za-z0-9+#_-]*)[ \\t]*\\n?(.*?)(?:```|$)", RegexOption.DOT_MATCHES_ALL)
        var pos = 0
        for (m in re.findAll(text)) {
            if (m.range.first > pos) out.add(Seg(false, text.substring(pos, m.range.first)))
            out.add(Seg(true, m.groupValues[2].trimEnd('\n'), m.groupValues[1]))
            pos = m.range.last + 1
        }
        if (pos < text.length) out.add(Seg(false, text.substring(pos)))
        return out.filter { it.text.isNotBlank() }
    }

    fun hasCode(text: String) = split(text).any { it.code }

    fun codeOnly(text: String) = split(text).filter { it.code }.joinToString("\n\n") { it.text }

    /** Chat-friendly prose: drop markdown bold/headings. */
    fun clean(prose: String): String = prose.replace("**", "").replace("__", "")
        .replace(Regex("(?m)^#{1,6}\\s*"), "")

    /** Text for the speaker: code blocks are replaced by a short spoken note. */
    fun speakable(text: String): String = split(text).joinToString(" ") {
        if (it.code) "I've put the code in the chat." else clean(it.text)
    }.trim()
}
