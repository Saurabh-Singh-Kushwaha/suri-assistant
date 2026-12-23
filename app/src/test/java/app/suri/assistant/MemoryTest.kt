package app.suri.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryTest {
    private fun mem(initial: String? = null, saved: MutableList<String> = ArrayList()) =
        Memory(initial) { saved.add(it) }

    @Test fun rememberAndRecall() {
        val m = mem()
        assertTrue(m.addFact("my favourite colour is blue"))
        assertTrue(!m.addFact("My favourite colour is blue"))     // duplicate
        assertEquals("Your favourite colour is blue.", m.recall("what is my favourite colour"))
        assertNull(m.recall("what is my phone number"))
    }

    @Test fun nameHandling() {
        val m = mem()
        m.setName("Saurabh")
        m.setName("Sam")
        assertEquals("Sam", m.name())
        assertEquals(1, m.facts().size)
        assertEquals("Your name is Sam.", m.recall("what is my name"))
        assertEquals("You are Sam.", m.recall("who am i"))
    }

    @Test fun flipPerson() {
        assertEquals("You like cricket.", Memory.flip("i like cricket"))
        assertEquals("You are 20.", Memory.flip("i am 20"))
    }

    @Test fun forgetFactsAndCommands() {
        val m = mem()
        m.addFact("i like cricket"); m.addFact("i like tea")
        m.addAlias("Party Mode!", "torch on")
        assertEquals(1, m.forget("cricket"))
        assertEquals(listOf("i like tea"), m.facts())
        assertEquals(1, m.forget("party mode"))
        assertTrue(m.aliases().isEmpty())
        assertEquals(0, m.forget("nothing like this"))
        assertEquals(1, m.forget("everything"))
        assertTrue(m.facts().isEmpty())
    }

    @Test fun persistsAndReloads() {
        val saved = ArrayList<String>()
        val m = mem(null, saved)
        m.addFact("i like tea"); m.addAlias("lights", "torch on")
        val again = Memory(saved.last()) { }
        assertEquals(listOf("i like tea"), again.facts())
        assertEquals("torch on", again.aliases()["lights"])
        assertTrue(Memory("not json") { }.facts().isEmpty())
    }
}
