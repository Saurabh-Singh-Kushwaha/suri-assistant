package app.suri.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenLogicTest {
    private var n = 0
    private fun e(label: String, l: Int, t: Int, r: Int, b: Int,
                  click: Boolean = true, edit: Boolean = false, cls: String = "android.widget.Button") =
        Elem(n++, label, cls, l, t, r, b, click, edit)

    // 1080x2000 screen
    private val send = e("Send", 900, 1800, 1060, 1900)
    private val attach = e("Attach file", 20, 1800, 120, 1900)
    private val field = e("Type a message", 140, 1800, 880, 1900, true, true, "android.widget.EditText")
    private val menu = e("More options", 960, 40, 1060, 140)
    private val back = e("Navigate up", 20, 40, 120, 140)
    private val title = e("Chats", 300, 40, 700, 140, false)
    private val all = listOf(send, attach, field, menu, back, title)
    private val colors = mapOf(send.index to "blue", attach.index to "grey",
        menu.index to "grey", back.index to "grey")

    private fun pick(q: String, es: List<Elem> = all): Pick =
        ScreenLogic.resolve(es, ScreenLogic.parseTarget(q), 1080, 2000) { colors[it.index] }

    private fun name(p: Pick) = (p as Pick.Found).elem.label

    @Test fun byText() {
        assertEquals("Send", name(pick("the send button")))
        assertEquals("Attach file", name(pick("attach")))
        assertEquals("More options", name(pick("more options")))
        assertTrue(pick("settings") is Pick.NotFound)
    }

    @Test fun byPosition() {
        assertEquals("Send", name(pick("button at the bottom right")))
        assertEquals("Attach file", name(pick("button at bottom left corner")))
        assertEquals("More options", name(pick("top right")))
        assertEquals("Navigate up", name(pick("top left button")))
    }

    @Test fun byColour() {
        assertEquals("Send", name(pick("blue button")))
        assertEquals("Send", name(pick("the blue button in the right corner")))
        assertTrue(pick("red button") is Pick.NotFound)
    }

    @Test fun byOrdinalAndKind() {
        assertEquals("Navigate up", name(pick("first button")))
        assertEquals("Send", name(pick("last button")))
        assertEquals("Type a message", name(pick("message box")))
    }

    @Test fun hinglishTargets() {
        assertEquals("Send", name(pick("neela button daayein neeche")))
        val t = ScreenLogic.parseTarget("laal button upar baayein")
        assertEquals("red", t.color); assertEquals("left", t.horiz); assertEquals("top", t.vert)
    }

    @Test fun sensitiveWords() {
        assertTrue(ScreenLogic.isSensitive("Send"))
        assertTrue(ScreenLogic.isSensitive("Place order"))
        assertTrue(ScreenLogic.isSensitive("Delete chat"))
        assertTrue(!ScreenLogic.isSensitive("Attach file"))
        assertTrue(!ScreenLogic.isSensitive("Settings"))
    }

    @Test fun colourNames() {
        assertEquals("blue", ScreenLogic.colorName(0xFF1A73E8.toInt()))
        assertEquals("red", ScreenLogic.colorName(0xFFD93025.toInt()))
        assertEquals("green", ScreenLogic.colorName(0xFF34A853.toInt()))
        assertEquals("yellow", ScreenLogic.colorName(0xFFFBBC04.toInt()))
        assertEquals("white", ScreenLogic.colorName(0xFFFFFFFF.toInt()))
        assertEquals("black", ScreenLogic.colorName(0xFF101418.toInt()))
        assertEquals("grey", ScreenLogic.colorName(0xFF8C97A3.toInt()))
        assertEquals("pink", ScreenLogic.colorName(0xFFF2467F.toInt()))
        assertEquals("blue", ScreenLogic.dominantColor(
            intArrayOf(0xFF1A73E8.toInt(), 0xFF1A73E8.toInt(), 0xFFFFFFFF.toInt())))
    }
}
