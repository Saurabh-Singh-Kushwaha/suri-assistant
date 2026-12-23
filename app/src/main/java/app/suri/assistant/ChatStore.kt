package app.suri.assistant

import android.content.Context
import java.util.concurrent.CopyOnWriteArrayList

data class Msg(val fromUser: Boolean, val text: String,
               val time: Long = System.currentTimeMillis())

/** Shared conversations: the chat screen AND hands-free mode write here. */
object ChatStore {
    private var chats: Chats? = null
    private val listeners = CopyOnWriteArrayList<(Msg) -> Unit>()

    @Synchronized
    fun init(ctx: Context) {
        if (chats != null) return
        val p = ctx.applicationContext.getSharedPreferences("suri_chat", Context.MODE_PRIVATE)
        chats = Chats(p.getString("chats", null), p.getString("msgs", null)) { json ->
            p.edit().putString("chats", json).remove("msgs").apply()
        }
    }

    private fun c() = chats ?: throw IllegalStateException("ChatStore.init not called")

    val activeId: String get() = c().activeId
    fun all(): List<Msg> = ArrayList(c().active().msgs)
    fun list(): List<Convo> = c().list()
    fun digest(): String = c().digest()

    /** Add to the active chat (or to [convId] if it is still the active one). */
    fun add(m: Msg, convId: String = c().activeId) {
        val ok = c().add(convId, m)
        if (ok && convId == c().activeId) listeners.forEach { it(m) }
    }

    fun newChat() = c().newChat()
    fun switchTo(id: String) = c().switchTo(id)
    fun delete(id: String) = c().delete(id)
    fun deleteAll() = c().deleteAll()

    fun listen(l: (Msg) -> Unit) { listeners.add(l) }
    fun unlisten(l: (Msg) -> Unit) { listeners.remove(l) }
}
