package app.suri.assistant

import org.json.JSONArray
import org.json.JSONObject

class Convo(val id: String, var title: String, val created: Long, var updated: Long,
            val msgs: MutableList<Msg>) {
    fun hasUserMsg() = msgs.any { it.fromUser }
}

/** Many conversations, one active. Pure (persisting is injected) so it is unit-tested. */
class Chats(initial: String?, legacyMsgs: String? = null, private val persist: (String) -> Unit) {
    companion object {
        const val MAX_CONVOS = 60
        const val MAX_MSGS = 300
        const val NEW_TITLE = "New chat"
        private var counter = 0
        @Synchronized private fun newId(): String =
            System.currentTimeMillis().toString(36) + (counter++).toString(36)

        fun titleFor(text: String): String {
            val t = text.trim().replace(Regex("\\s+"), " ")
            return if (t.length <= 40) t else t.take(38).trimEnd() + "…"
        }
    }

    private val convos = ArrayList<Convo>()
    var activeId: String = ""
        private set

    init {
        try {
            if (!initial.isNullOrBlank()) {
                val o = JSONObject(initial)
                val a = o.getJSONArray("convos")
                for (i in 0 until a.length()) {
                    val c = a.getJSONObject(i)
                    val ms = ArrayList<Msg>()
                    val ma = c.getJSONArray("msgs")
                    for (j in 0 until ma.length()) {
                        val m = ma.getJSONObject(j)
                        ms.add(Msg(m.getBoolean("u"), m.getString("t"), m.optLong("ts")))
                    }
                    convos.add(Convo(c.getString("id"), c.optString("title", NEW_TITLE),
                        c.optLong("created"), c.optLong("updated"), ms))
                }
                activeId = o.optString("active")
            } else if (!legacyMsgs.isNullOrBlank()) {
                val a = JSONArray(legacyMsgs)
                val ms = ArrayList<Msg>()
                for (i in 0 until a.length()) {
                    val m = a.getJSONObject(i)
                    ms.add(Msg(m.getBoolean("u"), m.getString("t"), m.optLong("ts")))
                }
                if (ms.isNotEmpty()) {
                    val c = Convo(newId(), NEW_TITLE, ms.first().time, ms.last().time, ms)
                    retitle(c)
                    convos.add(c)
                    activeId = c.id
                }
            }
        } catch (e: Exception) { convos.clear(); activeId = "" }
        if (convos.none { it.id == activeId }) {
            if (convos.isEmpty()) convos.add(blank())
            activeId = convos.maxByOrNull { it.updated }!!.id
        }
    }

    private fun blank(): Convo {
        val now = System.currentTimeMillis()
        return Convo(newId(), NEW_TITLE, now, now, ArrayList())
    }

    private fun retitle(c: Convo) {
        val first = c.msgs.firstOrNull { it.fromUser }
        c.title = if (first != null) titleFor(first.text) else NEW_TITLE
    }

    @Synchronized fun active(): Convo = convos.first { it.id == activeId }
    @Synchronized fun get(id: String): Convo? = convos.firstOrNull { it.id == id }

    /** Chats worth listing, newest first. The empty active chat is not listed. */
    @Synchronized fun list(): List<Convo> =
        convos.filter { it.msgs.isNotEmpty() }.sortedByDescending { it.updated }

    @Synchronized fun add(id: String, m: Msg): Boolean {
        val c = convos.firstOrNull { it.id == id } ?: return false
        c.msgs.add(m)
        while (c.msgs.size > MAX_MSGS) c.msgs.removeAt(0)
        c.updated = m.time
        if (m.fromUser && c.title == NEW_TITLE) c.title = titleFor(m.text)
        save()
        return true
    }

    /** Start a fresh chat (re-uses the active one if the user never wrote in it). */
    @Synchronized fun newChat(): Convo {
        val cur = active()
        if (!cur.hasUserMsg()) { cur.msgs.clear(); save(); return cur }
        val c = blank()
        convos.add(c)
        activeId = c.id
        trim()
        save()
        return c
    }

    @Synchronized fun switchTo(id: String): Boolean {
        if (convos.none { it.id == id }) return false
        activeId = id
        save()
        return true
    }

    /** Deletes a chat. If it was the active one, a fresh blank chat becomes active. */
    @Synchronized fun delete(id: String) {
        val wasActive = id == activeId
        convos.removeAll { it.id == id }
        if (wasActive || convos.none { it.id == activeId }) {
            val b = blank()
            convos.add(b)
            activeId = b.id
        }
        save()
    }

    @Synchronized fun deleteAll() {
        convos.clear()
        val b = blank()
        convos.add(b)
        activeId = b.id
        save()
    }

    /** A short reminder of recent talk in OTHER chats, so SURI feels continuous. */
    @Synchronized fun digest(maxConvos: Int = 3, perConvo: Int = 6): String {
        val others = convos.filter { it.id != activeId && it.msgs.isNotEmpty() }
            .sortedByDescending { it.updated }.take(maxConvos)
        if (others.isEmpty()) return ""
        return buildString {
            for (c in others) {
                append("Chat \"").append(c.title).append("\":\n")
                for (m in c.msgs.takeLast(perConvo)) {
                    append(if (m.fromUser) "  User: " else "  SURI: ")
                    append(m.text.replace('\n', ' ').take(160)).append('\n')
                }
            }
        }
    }

    private fun trim() {
        while (convos.size > MAX_CONVOS) {
            val oldest = convos.filter { it.id != activeId }.minByOrNull { it.updated } ?: break
            convos.remove(oldest)
        }
    }

    private fun save() {
        val a = JSONArray()
        for (c in convos) {
            val ms = JSONArray()
            for (m in c.msgs) ms.put(JSONObject().put("u", m.fromUser).put("t", m.text).put("ts", m.time))
            a.put(JSONObject().put("id", c.id).put("title", c.title)
                .put("created", c.created).put("updated", c.updated).put("msgs", ms))
        }
        persist(JSONObject().put("active", activeId).put("convos", a).toString())
    }
}
