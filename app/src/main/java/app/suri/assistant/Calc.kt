package app.suri.assistant

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

/** Tiny calculator: spoken maths ("12 times 7") → expression → value. */
object Calc {
    private val FILLER = Regex(
        "\\b(?:what's|what is|whats|calculate|compute|how much is|" +
            "equals|equal to|solve|tell me|kitna hai|kitne hote hain)\\b")

    /** Returns a normalised expression like "12*7", or null if [text]
     *  is not a calculation. */
    fun fromSpeech(text: String): String? {
        var s = " " + text.lowercase() + " "
        s = s.replace(FILLER, " ")
        s = s.replace(Regex("\\b(?:multiplied by|multiply by|times|into)\\b"), "*")
        s = s.replace(Regex("\\b(?:divided by|divide by|over)\\b"), "/")
        s = s.replace(Regex("\\b(?:plus|add)\\b"), "+")
        s = s.replace(Regex("\\b(?:minus|subtract)\\b"), "-")
        s = s.replace(Regex("(?<=\\d)\\s*x\\s*(?=\\d)"), "*")
        s = s.trim()
        if (!Regex("^[0-9+\\-*/(). ]+$").matches(s)) return null
        if (s.none { it.isDigit() }) return null
        if (s.none { it in "+-*/" }) return null
        s = s.replace(Regex("\\s+"), "")
        return if (eval(s) != null) s else null
    }

    fun eval(expr: String): Double? = try {
        P(expr).parse()
    } catch (e: Exception) {
        null
    }

    fun format(d: Double): String =
        if (d == Math.floor(d) && abs(d) < 1e15) d.toLong().toString()
        else BigDecimal(d).setScale(6, RoundingMode.HALF_UP)
            .stripTrailingZeros().toPlainString()

    private class P(val s: String) {
        var i = 0
        fun parse(): Double {
            val v = expr()
            if (i != s.length) throw IllegalArgumentException("trailing")
            if (v.isNaN() || v.isInfinite()) throw ArithmeticException()
            return v
        }

        fun expr(): Double {
            var v = term()
            while (i < s.length && (s[i] == '+' || s[i] == '-')) {
                val op = s[i++]
                val r = term()
                v = if (op == '+') v + r else v - r
            }
            return v
        }

        fun term(): Double {
            var v = factor()
            while (i < s.length && (s[i] == '*' || s[i] == '/')) {
                val op = s[i++]
                val r = factor()
                v = if (op == '*') v * r else v / r
            }
            return v
        }

        fun factor(): Double {
            if (i < s.length && s[i] == '-') { i++; return -factor() }
            if (i < s.length && s[i] == '+') { i++; return factor() }
            if (i < s.length && s[i] == '(') {
                i++
                val v = expr()
                if (i >= s.length || s[i] != ')') throw IllegalArgumentException("paren")
                i++
                return v
            }
            val st = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            if (st == i) throw IllegalArgumentException("number")
            return s.substring(st, i).toDouble()
        }
    }
}
