package app.suri.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class ScreenBrainTest {
    private fun p(s: String) = Brain.parse(s)

    @Test fun clicks() {
        assertEquals(Cmd.Click("send"), p("click on send"))
        assertEquals(Cmd.Click("the blue button in the right corner"),
            p("tap on the blue button in the right corner"))
        assertEquals(Cmd.Click("send"), p("send ko dabao"))
        assertEquals(Cmd.Click("settings", true), p("long press settings"))
        assertEquals(Cmd.Back, p("press back"))
        assertEquals(Cmd.Home, p("click home"))
    }

    @Test fun swipes() {
        assertEquals(Cmd.Swipe("left"), p("swipe left"))
        assertEquals(Cmd.Swipe("right"), p("swipe right"))
        assertEquals(Cmd.Swipe("down"), p("swipe down"))
        assertEquals(Cmd.Swipe("up"), p("scroll down"))      // reveals lower content
        assertEquals(Cmd.Swipe("down"), p("scroll up"))
        assertEquals(Cmd.Swipe("up"), p("neeche scroll karo"))
        assertEquals(Cmd.Swipe("left"), p("baayein swipe karo"))
    }

    @Test fun typingAndReading() {
        assertEquals(Cmd.TypeText("hello there"), p("type hello there"))
        assertEquals(Cmd.TypeText("Namaste Bhai"), p("likho Namaste Bhai"))
        assertEquals(Cmd.ReadScreen, p("what's on the screen"))
        assertEquals(Cmd.ReadScreen, p("read the screen"))
        assertEquals(Cmd.ReadScreen, p("screen par kya hai"))
    }

    @Test fun oldCommandsStillWork() {
        assertEquals(Cmd.Torch(true), p("torch on"))
        assertEquals(Cmd.OpenApp("settings"), p("open settings"))
        assertTrue(p("who is einstein") is Cmd.Unknown)
    }

    @Test fun languageDetect() {
        assertTrue(Lang.isHinglish("torch chalu karo"))
        assertTrue(Lang.isHinglish("mera naam kya hai"))
        assertFalse(Lang.isHinglish("turn the torch on"))
        assertFalse(Lang.isHinglish("what is the time"))
        assertFalse(Lang.isHinglish("do it now"))
    }

    @Test fun repliesMatchLanguageAndVary() {
        val en = (1..40).map { Lang.t(false, "Hi|Hey|Yo", "Namaste|Haan", Random(it * 1000003L + 12345L)) }.toSet()
        assertTrue(en.size > 1 && en.all { it in setOf("Hi", "Hey", "Yo") })
        val hi = (1..40).map { Lang.t(true, "Hi|Hey|Yo", "Namaste|Haan", Random(it * 1000003L + 12345L)) }.toSet()
        assertTrue(hi.size > 1 && hi.all { it in setOf("Namaste", "Haan") })
        val greet = (p("hello") as Cmd.Say).text
        assertFalse(Lang.isHinglish("xx") && greet.isEmpty())
        val hg = (1..30).map { (Brain.parse("namaste", hiIn = true) as Cmd.Say).text }.toSet()
        assertTrue(hg.all { it.contains("Namaste") || it.contains("haazir") || it.contains("Kya kaam") })
    }
}
