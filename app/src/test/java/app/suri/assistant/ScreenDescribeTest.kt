package app.suri.assistant

import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenDescribeTest {
    @Test fun describesNumberedElements() {
        val es = listOf(
            Elem(0, "More options", "android.widget.ImageButton", 960, 40, 1060, 140, true, false),
            Elem(1, "Type a message", "android.widget.EditText", 140, 1800, 880, 1900, true, true),
            Elem(2, "Send", "android.widget.Button", 900, 1800, 1060, 1900, true, false),
            Elem(3, "Chats", "android.widget.TextView", 300, 40, 700, 140, false, false))
        val d = ScreenLogic.describe(es, 1080, 2000)
        assertTrue(d.contains("[0] icon-button \"More options\" top-right"))
        assertTrue(d.contains("[1] input \"Type a message\" bottom-center"))
        assertTrue(d.contains("[2] button \"Send\" bottom-right"))
        assertTrue(d.contains("[3] text \"Chats\" top-center"))
        assertTrue(d.indexOf("[3]") < d.indexOf("[2]"))             // top-to-bottom order
    }
}
