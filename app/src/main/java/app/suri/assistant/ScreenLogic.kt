package app.suri.assistant

/** One thing visible on screen (label + where it is + what it can do). */
data class Elem(
    val index: Int, val label: String, val cls: String,
    val l: Int, val t: Int, val r: Int, val b: Int,
    val clickable: Boolean, val editable: Boolean
) {
    val cx get() = (l + r) / 2
    val cy get() = (t + b) / 2
    val area get() = maxOf(0, r - l) * maxOf(0, b - t)
}

enum class Kind { BUTTON, FIELD, IMAGE, SWITCH, TAB, LINK }

/** What the user described: "the blue button in the bottom right corner". */
data class Target(
    val text: String, val color: String?, val horiz: String?, val vert: String?,
    val ordinal: Int?, val kind: Kind?
)

sealed class Pick {
    data class Found(val elem: Elem, val candidates: Int) : Pick()
    data class NotFound(val reason: String) : Pick()
}

/** Pure matching logic (unit-tested): no Android in here. */
object ScreenLogic {
    private val COLORS = mapOf(
        "blue" to "blue", "neela" to "blue", "neeli" to "blue",
        "red" to "red", "laal" to "red", "lal" to "red",
        "green" to "green", "hara" to "green", "hari" to "green",
        "yellow" to "yellow", "peela" to "yellow", "peeli" to "yellow",
        "orange" to "orange", "purple" to "purple", "violet" to "purple",
        "pink" to "pink", "gulabi" to "pink",
        "black" to "black", "kala" to "black", "kali" to "black",
        "white" to "white", "safed" to "white",
        "grey" to "grey", "gray" to "grey")
    private val HORIZ = mapOf("left" to "left", "baayein" to "left", "bayen" to "left",
        "right" to "right", "daayein" to "right", "dayen" to "right", "daaye" to "right",
        "center" to "center", "centre" to "center", "middle" to "center", "beech" to "center")
    private val VERT = mapOf("top" to "top", "upper" to "top", "upar" to "top",
        "bottom" to "bottom", "lower" to "bottom", "neeche" to "bottom", "niche" to "bottom")
    private val ORD = mapOf("first" to 1, "1st" to 1, "pehla" to 1, "pehli" to 1,
        "second" to 2, "2nd" to 2, "doosra" to 2, "third" to 3, "3rd" to 3,
        "fourth" to 4, "4th" to 4, "last" to -1, "aakhri" to -1)
    private val KINDS = mapOf("button" to Kind.BUTTON, "btn" to Kind.BUTTON,
        "icon" to Kind.BUTTON, "field" to Kind.FIELD, "box" to Kind.FIELD,
        "textbox" to Kind.FIELD, "input" to Kind.FIELD, "bar" to Kind.FIELD,
        "image" to Kind.IMAGE, "picture" to Kind.IMAGE, "photo" to Kind.IMAGE,
        "switch" to Kind.SWITCH, "toggle" to Kind.SWITCH, "checkbox" to Kind.SWITCH,
        "tab" to Kind.TAB, "link" to Kind.LINK)
    private val FILLER = setOf("the", "a", "an", "on", "that", "this", "at", "in", "of",
        "to", "side", "part", "please", "one", "wala", "wali", "ko", "par", "pe", "me",
        "mein", "ka", "ki", "ke", "hai", "se", "corner", "corners", "and", "it", "my")
    private val SENSITIVE = setOf("send", "pay", "payment", "delete", "remove", "buy",
        "order", "purchase", "confirm", "transfer", "submit", "post", "uninstall",
        "install", "checkout", "subscribe", "donate", "withdraw", "erase", "reset",
        "format", "bhejo", "place", "publish", "tweet", "share")

    /** Will tapping this label do something hard to undo? */
    fun isSensitive(label: String): Boolean =
        Brain.norm(label).split(' ').any { it in SENSITIVE }

    fun parseTarget(raw: String): Target {
        var color: String? = null
        var horiz: String? = null
        var vert: String? = null
        var ord: Int? = null
        var kind: Kind? = null
        val text = ArrayList<String>()
        for (w in Brain.norm(raw).split(' ').filter { it.isNotBlank() }) {
            when {
                w in COLORS -> color = COLORS[w]
                w in HORIZ -> horiz = HORIZ[w]
                w in VERT -> vert = VERT[w]
                w in ORD -> ord = ORD[w]
                w in KINDS -> kind = KINDS[w]
                w in FILLER -> {}
                else -> text.add(w)
            }
        }
        return Target(text.joinToString(" "), color, horiz, vert, ord, kind)
    }

    private fun stem(w: String) = if (w.length > 3 && w.endsWith("s")) w.dropLast(1) else w

    private fun tokens(s: String) = Brain.norm(s).split(' ')
        .filter { it.isNotBlank() && it != "and" }.map { stem(it) }

    /** 0 = no match … 100 = exact. */
    fun matchScore(label: String, query: String): Int {
        val l = Brain.norm(label)
        val q = Brain.norm(query)
        if (l.isEmpty() || q.isEmpty()) return 0
        if (l == q) return 100
        val lt = tokens(label)
        val qt = tokens(query)
        if (lt == qt) return 95
        if (l.startsWith("$q ")) return 80
        if (" $l ".contains(" $q ")) return 70
        if (l.contains(q)) return 50
        if (qt.isNotEmpty() && qt.all { it in lt }) return 40
        val hit = qt.count { it in lt }
        if (qt.size >= 2 && hit * 2 > qt.size) return 20
        return 0
    }

    fun resolve(elems: List<Elem>, tg: Target, w: Int, h: Int,
                colorOf: (Elem) -> String?): Pick {
        var pool: List<Elem>
        if (tg.text.isNotBlank()) {
            val scored = elems.map { it to matchScore(it.label, tg.text) }.filter { it.second > 0 }
            if (scored.isEmpty()) return Pick.NotFound("I can't see anything labelled “${tg.text}”.")
            val best = scored.maxOf { it.second }
            pool = scored.filter { it.second == best }.map { it.first }
            val act = pool.filter { it.clickable || it.editable }
            if (act.isNotEmpty()) pool = act
        } else {
            pool = elems.filter { it.clickable || it.editable }
        }
        when (tg.kind) {
            Kind.FIELD -> pool.filter { it.editable }.takeIf { it.isNotEmpty() }?.let { pool = it }
            Kind.IMAGE -> pool.filter { it.cls.contains("Image") }.takeIf { it.isNotEmpty() }?.let { pool = it }
            Kind.SWITCH -> pool.filter {
                it.cls.contains("Switch") || it.cls.contains("CheckBox") || it.cls.contains("Toggle")
            }.takeIf { it.isNotEmpty() }?.let { pool = it }
            Kind.BUTTON -> pool.filter { it.clickable }.takeIf { it.isNotEmpty() }?.let { pool = it }
            else -> {}
        }
        if (pool.isEmpty()) return Pick.NotFound("I can't see anything tappable that matches.")
        if (tg.color != null) {
            pool = pool.filter { colorOf(it) == tg.color }
            if (pool.isEmpty()) return Pick.NotFound("I can't see a ${tg.color} one on this screen.")
        }
        val ordered = pool.sortedWith(compareBy({ it.t / 40 }, { it.l }))
        val chosen: Elem = when {
            tg.ordinal != null -> {
                val n = tg.ordinal
                val idx = if (n < 0) ordered.size - 1 else n - 1
                if (idx !in ordered.indices)
                    return Pick.NotFound("There are only ${ordered.size} matching things here.")
                ordered[idx]
            }
            tg.horiz != null || tg.vert != null ->
                pool.minWith(compareBy({ regionScore(it, tg, w, h) }, { it.area }))
            else -> pool.minWith(compareBy({ it.area }, { it.t }, { it.l }))
        }
        return Pick.Found(chosen, pool.size)
    }

    private fun regionScore(e: Elem, tg: Target, w: Int, h: Int): Double {
        val fx = e.cx.toDouble() / w
        val fy = e.cy.toDouble() / h
        var s = 0.0
        when (tg.horiz) { "left" -> s += fx; "right" -> s += 1 - fx; "center" -> s += Math.abs(fx - 0.5) * 2 }
        when (tg.vert) { "top" -> s += fy; "bottom" -> s += 1 - fy; "center" -> s += Math.abs(fy - 0.5) * 2 }
        return s
    }

    // ---- colours (sampled from a screenshot by the Android side) --------------
    fun colorName(argb: Int): String {
        val r = (argb shr 16 and 255) / 255f
        val g = (argb shr 8 and 255) / 255f
        val b = (argb and 255) / 255f
        val mx = maxOf(r, g, b)
        val mn = minOf(r, g, b)
        val d = mx - mn
        val v = mx
        val s = if (mx == 0f) 0f else d / mx
        if (v < 0.2f) return "black"
        if (s < 0.18f) return if (v > 0.85f) "white" else "grey"
        var hue = when (mx) {
            r -> 60f * (((g - b) / d) % 6)
            g -> 60f * (((b - r) / d) + 2)
            else -> 60f * (((r - g) / d) + 4)
        }
        if (hue < 0) hue += 360f
        return when {
            hue < 15f || hue >= 345f -> "red"
            hue < 40f -> "orange"
            hue < 70f -> "yellow"
            hue < 170f -> "green"
            hue < 255f -> "blue"
            hue < 290f -> "purple"
            else -> "pink"
        }
    }

    /** Most common colour name among [pixels] (ARGB ints). */
    fun dominantColor(pixels: IntArray): String? {
        if (pixels.isEmpty()) return null
        return pixels.map { colorName(it) }.groupingBy { it }.eachCount()
            .maxByOrNull { it.value }?.key
    }

    // ---- describing the screen to the AI ---------------------------------------
    private fun pos(e: Elem, w: Int, h: Int): String {
        val fx = e.cx.toDouble() / w
        val fy = e.cy.toDouble() / h
        val col = when { fx < 0.33 -> "left"; fx < 0.66 -> "center"; else -> "right" }
        val row = when { fy < 0.33 -> "top"; fy < 0.66 -> "middle"; else -> "bottom" }
        return if (row == "middle" && col == "center") "center" else "$row-$col"
    }

    private fun kindOf(e: Elem): String = when {
        e.editable || e.cls.contains("EditText") -> "input"
        e.cls.contains("Switch") || e.cls.contains("CheckBox") || e.cls.contains("Toggle") -> "switch"
        e.cls.contains("Image") -> if (e.clickable) "icon-button" else "image"
        e.cls.contains("Button") -> "button"
        e.clickable -> "clickable"
        else -> "text"
    }

    /** Numbered list the AI reads. Ids are the [Elem.index] values. */
    fun describe(elems: List<Elem>, w: Int, h: Int, max: Int = 70): String {
        val shown = elems.filter { it.label.isNotBlank() || it.clickable || it.editable }
            .sortedWith(compareBy({ it.t / 60 }, { it.l })).take(max)
        if (shown.isEmpty()) return "(nothing readable on the screen)"
        return shown.joinToString("\n") {
            val label = it.label.replace('\n', ' ').take(60)
            "[${it.index}] ${kindOf(it)} \"$label\" ${pos(it, w, h)}"
        }
    }
}
