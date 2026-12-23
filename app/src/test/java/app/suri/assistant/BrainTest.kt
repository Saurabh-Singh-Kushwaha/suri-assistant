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
        assertTrue(p("what is the speed of sound") is Cmd.Unknown)
    }

    @Test fun infoCommands() {
        assertEquals(Cmd.Battery, p("battery kaisa hai"))
        assertEquals(Cmd.Battery, p("what's my battery"))
        assertEquals(Cmd.Time, p("what's the time"))
        assertEquals(Cmd.Time, p("What time is it?"))
        assertEquals(Cmd.Today, p("what is today's date"))
        assertEquals(Cmd.Today, p("what day is it today"))
        assertTrue(p("what is time complexity") is Cmd.Unknown)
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
        assertTrue(p("what is 2024") is Cmd.Unknown)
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
        assertEquals(Cmd.Unknown("albert einstein"), p("who is Albert Einstein?"))
        assertEquals(Cmd.Ask("albert einstein"), p("search Albert Einstein"))
        assertEquals(Cmd.Ask("black holes"), p("black holes search karo"))
        assertEquals("albert einstein", Brain.topic("Who is Albert Einstein?"))
        assertEquals("black hole", Brain.topic("what is a black hole"))
    }

    @Test fun navigationAndTalk() {
        assertEquals(Cmd.Back, p("go back"))
        assertEquals(Cmd.Home, p("home screen"))
        assertEquals(Cmd.Recents, p("recent apps"))
        assertEquals(Cmd.Paste, p("paste"))
        assertEquals(Cmd.Wifi, p("turn on wifi"))
        assertTrue(p("what is wifi") is Cmd.Unknown)
        assertEquals(Cmd.Sleep, p("sleep"))
        assertEquals(Cmd.Joke, p("tell me a joke"))
        assertTrue(p("hello") is Cmd.Say)
        assertTrue(p("thank you") is Cmd.Say)
        assertTrue(p("") is Cmd.Say)
    }

    @Test fun offerAndYes() {
        assertEquals(Cmd.Ask("albert einstein"), Brain.parse("yes", pending = "albert einstein"))
        assertEquals(Cmd.Ask("albert einstein"), Brain.parse("haan", pending = "albert einstein"))
        assertTrue(Brain.parse("no", pending = "x") is Cmd.Say)
        // not an answer to the offer → normal parsing
        assertEquals(Cmd.Torch(true), Brain.parse("torch on", pending = "x"))
        // without a pending offer "yes" is not a search
        assertTrue(Brain.parse("yes") is Cmd.Unknown)
    }

    @Test fun memoryCommands() {
        assertEquals(Cmd.SetName("Saurabh"), p("my name is saurabh"))
        assertEquals(Cmd.SetName("Saurabh Kumar"), p("call me Saurabh Kumar"))
        assertEquals(Cmd.SetName("Rahul"), p("mera naam rahul hai"))
        assertEquals(Cmd.Remember("my favourite colour is blue"),
            p("remember that my favourite colour is blue"))
        assertEquals(Cmd.Remember("i like cricket"), p("yaad rakho ki i like cricket"))
        assertEquals(Cmd.Forget("cricket"), p("forget cricket"))
        assertEquals(Cmd.Forget("everything"), p("forget everything"))
        assertEquals(Cmd.ListMemory, p("what do you remember"))
        assertTrue(p("what is my favourite colour") is Cmd.Recall)
        assertTrue(p("mera naam kya hai") is Cmd.Recall)
        assertTrue(p("who am i") is Cmd.Recall)
        // device questions about "my" things still go to the device
        assertEquals(Cmd.Battery, p("what is my battery"))
    }

    @Test fun teachingCommands() {
        assertEquals(Cmd.Teach("party mode", "torch on"), p("When I say party mode, torch on"))
        assertEquals(Cmd.Teach("good night", "volume down"),
            p("when I say good night then volume down"))
        assertEquals(Cmd.Teach("lights", "torch on"), p("teach: lights means torch on"))
        val al = mapOf("party mode" to "torch on")
        assertEquals(Cmd.Torch(true), Brain.parse("Party mode!", al))
    }

    @Test fun hinglish() {
        assertEquals(Cmd.Torch(true), p("torch jalao"))
        assertEquals(Cmd.Torch(false), p("torch band karo"))
        assertEquals(Cmd.Volume(Level.UP), p("awaaz badhao"))
        assertEquals(Cmd.Volume(Level.DOWN), p("awaaz kam karo"))
        assertEquals(Cmd.Brightness(Level.UP), p("roshni badhao"))
        assertEquals(Cmd.Battery, p("battery kitni hai"))
        assertEquals(Cmd.Time, p("time batao"))
        assertEquals(Cmd.OpenApp("youtube"), p("youtube kholo"))
        assertEquals(Cmd.OpenApp("camera"), p("camera kholo"))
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
