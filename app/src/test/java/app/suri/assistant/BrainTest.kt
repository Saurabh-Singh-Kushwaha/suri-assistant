package app.suri.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrainTest {
    private fun p(s: String) = Brain.parse(s)

    @Test fun torch() {
        assertEquals(Cmd.Torch(true), p("torch on"))
        assertEquals(Cmd.Torch(true), p("Turn on the torch"))
        assertEquals(Cmd.Torch(false), p("turn off the torch"))
        assertEquals(Cmd.Torch(false), p("torch band karo"))
        assertEquals(Cmd.Torch(true), p("flashlight on."))
        assertEquals(Cmd.Torch(null), p("torch"))
        assertEquals(Cmd.Torch(true), p(Brain.stripWake("Hey Suri, torch on")))
    }

    @Test fun volumeAndBrightness() {
        assertEquals(Cmd.Volume(Level.UP), p("volume up"))
        assertEquals(Cmd.Volume(Level.DOWN), p("volume down"))
        assertEquals(Cmd.Volume(Level.MUTE), p("mute"))
        assertEquals(Cmd.Volume(Level.MAX), p("volume max"))
        assertEquals(Cmd.Volume(Level.DOWN), p("sound down"))
        assertEquals(Cmd.Brightness(Level.MAX), p("brightness full"))
        assertEquals(Cmd.Brightness(Level.DOWN), p("dim the screen"))
        assertTrue(p("what is the speed of sound") is Cmd.Ask)
    }

    @Test fun infoCommands() {
        assertEquals(Cmd.Battery, p("battery kaisa hai"))
        assertEquals(Cmd.Battery, p("what's my battery"))
        assertEquals(Cmd.Time, p("what's the time"))
        assertEquals(Cmd.Time, p("What time is it?"))
        assertEquals(Cmd.Today, p("what is today's date"))
        assertEquals(Cmd.Today, p("what day is it today"))
        assertTrue(p("what is time complexity") is Cmd.Ask)
        assertEquals(Cmd.Weather("delhi"), p("weather in Delhi"))
        assertEquals(Cmd.Weather(null), p("what's the weather"))
        assertEquals(Cmd.Weather("mumbai"), p("mumbai mein mausam kaisa hai"))
    }

    @Test fun maths() {
        assertEquals(Cmd.Calc("12*7"), p("what is 12 times 7"))
        assertEquals(Cmd.Calc("5+3"), p("5 plus 3"))
        assertEquals(Cmd.Calc("100/4"), p("100 divided by 4"))
        assertEquals(Cmd.Calc("2+2"), p("2+2"))
        assertEquals(Cmd.Calc("6*7"), p("calculate 6 x 7"))
        assertTrue(p("what is 2024") is Cmd.Ask)
    }

    @Test fun appsAndSearch() {
        assertEquals(Cmd.OpenApp("youtube"), p("open youtube"))
        assertEquals(Cmd.OpenApp("whatsapp"), p("Open WhatsApp"))
        assertEquals(Cmd.OpenApp("play store"), p("open the play store app"))
        assertEquals(Cmd.OpenApp("camera"), p("camera kholo"))
        assertEquals(Cmd.OpenUrl("google.com"), p("open google.com"))
        assertEquals(Cmd.YouTube("despacito"), p("play despacito on youtube"))
        assertEquals(Cmd.YouTube("lofi beats"), p("youtube search lofi beats"))
        assertEquals(Cmd.Dial("98765 43210"), p("call 98765 43210"))
        assertEquals(Cmd.Browse("best phones"), p("google best phones"))
        assertEquals(Cmd.Ask("black holes"), p("search black holes"))
        assertEquals(Cmd.Ask("who is albert einstein"), p("who is Albert Einstein?"))
        assertEquals("albert einstein", Brain.topic("Who is Albert Einstein?"))
        assertEquals("black hole", Brain.topic("what is a black hole"))
    }

    @Test fun navigationAndTalk() {
        assertEquals(Cmd.Back, p("go back"))
        assertEquals(Cmd.Home, p("home screen"))
        assertEquals(Cmd.Recents, p("recent apps"))
        assertEquals(Cmd.Paste, p("paste"))
        assertEquals(Cmd.Wifi, p("turn on wifi"))
        assertTrue(p("what is wifi") is Cmd.Ask)
        assertEquals(Cmd.Sleep, p("sleep"))
        assertEquals(Cmd.Joke, p("tell me a joke"))
        assertTrue(p("hello") is Cmd.Say)
        assertTrue(p("thank you") is Cmd.Say)
        assertTrue(p("") is Cmd.Say)
    }

    @Test fun wakeWord() {
        assertTrue(Brain.containsWake("hey suri torch on"))
        assertTrue(Brain.containsWake("Hey Siri what time is it"))
        assertEquals("torch on", Brain.stripWake("hey suri torch on"))
        assertEquals("", Brain.stripWake("suri"))
        assertEquals("what time is it", Brain.stripWake("uh hey siri what time is it"))
        assertTrue(!Brain.containsWake("surinam is a country"))
    }

    @Test fun calculator() {
        assertEquals(14.0, Calc.eval("2+3*4")!!, 1e-9)
        assertEquals(20.0, Calc.eval("(2+3)*4")!!, 1e-9)
        assertEquals(2.5, Calc.eval("10/4")!!, 1e-9)
        assertNull(Calc.eval("1/0"))
        assertNull(Calc.eval("2+"))
        assertEquals("14", Calc.format(14.0))
        assertEquals("2.5", Calc.format(2.5))
        assertEquals("0.333333", Calc.format(1.0 / 3))
    }
}
