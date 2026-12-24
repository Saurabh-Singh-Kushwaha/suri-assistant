package app.suri.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatsTest {
    private var saved: String? = null
    private fun make(initial: String? = saved, legacy: String? = null) = Chats(initial, legacy) { saved = it }

    @Test fun multiChatLifecycle() {
        val c = make()
        val first = c.active().id
        c.add(first, Msg(false, "Hi"))
        assertTrue(c.list().isNotEmpty())
        c.add(first, Msg(true, "Plan my Delhi trip please"))
        assertEquals("Plan my Delhi trip please", c.active().title)
        Thread.sleep(5)                                       // distinct timestamps
        val second = c.newChat()
        Thread.sleep(5)
        assertFalse(second.id == first)
        c.add(second.id, Msg(true, "Write a website"))
        assertEquals(2, c.list().size)
        assertEquals(second.id, c.list().first().id)         // newest first
        assertTrue(c.switchTo(first)); assertEquals(first, c.activeId)
        c.delete(first)                                       // deleting the active chat
        assertEquals(1, c.list().size)
        assertFalse(c.activeId == first)
        assertTrue(c.get(first) == null)
    }

    @Test fun emptyChatIsReused() {
        val c = make()
        val a = c.active().id
        assertEquals(a, c.newChat().id)                       // never wrote in it
    }

    @Test fun persistsAndReloads() {
        val c = make()
        c.add(c.active().id, Msg(true, "remember me"))
        val again = make(saved)
        assertEquals("remember me", again.active().msgs.first().text)
    }

    @Test fun migratesOldHistory() {
        val legacy = """[{"u":true,"t":"old question","ts":5},{"u":false,"t":"old answer","ts":6}]"""
        val c = make(null, legacy)
        assertEquals(2, c.active().msgs.size)
        assertEquals("old question", c.active().title)
    }

    @Test fun digestShowsOtherChatsOnly() {
        val c = make()
        val a = c.active().id
        c.add(a, Msg(true, "my exam is on Friday"))
        c.add(a, Msg(false, "Good luck!"))
        c.newChat()
        val d = c.digest()
        assertTrue(d.contains("my exam is on Friday") && d.contains("Good luck"))
        c.deleteAll()
        assertEquals("", c.digest())
    }
}
