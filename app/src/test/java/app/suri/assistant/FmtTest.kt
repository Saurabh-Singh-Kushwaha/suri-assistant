package app.suri.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FmtTest {
    private val reply = "Sure!\n```html\n<h1>Hi</h1>\n```\nSave as index.html and open it."

    @Test fun splitsCode() {
        val s = Fmt.split(reply)
        assertEquals(3, s.size)
        assertTrue(s[1].code); assertEquals("<h1>Hi</h1>", s[1].text); assertEquals("html", s[1].lang)
        assertTrue(Fmt.hasCode(reply)); assertFalse(Fmt.hasCode("no code here"))
        assertEquals("<h1>Hi</h1>", Fmt.codeOnly(reply))
    }

    @Test fun unclosedFenceStillWorks() {
        val s = Fmt.split("Here:\n```py\nprint(1)")
        assertTrue(s.last().code); assertEquals("print(1)", s.last().text)
    }

    @Test fun speechSkipsCode() {
        val sp = Fmt.speakable(reply)
        assertFalse(sp.contains("<h1>")); assertTrue(sp.contains("put the code in the chat"))
        assertEquals("Hello there", Fmt.clean("**Hello** there"))
    }
}
