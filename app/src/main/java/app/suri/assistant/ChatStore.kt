package app.suri.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

data class Msg(val fromUser: Boolean, val text: String,
               val time: Long = System.currentTimeMillis())

/** Shared conversation: the chat screen AND hands-free mode write here. */
object ChatStore {
    private val msgs = ArrayList<Msg>()
    private val listeners = CopyOnWriteArrayList<(Msg) -> Unit>()
    private var prefs: android.content.SharedPreferences? = null

    @Synchronized
    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences("suri_chat", Context.MODE_PRIVATE)
        prefs = p
        try {
            val a = JSONArray(p.getString("msgs", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                msgs.add(Msg(o.getBoolean("u"), o.getString("t"), o.optLong("ts")))
            }
        } catch (e: Exception) { msgs.clear() }
    }

    @Synchronized fun all(): List<Msg> = ArrayList(msgs)

    fun add(m: Msg) {
        synchronized(this) {
            msgs.add(m)
            while (msgs.size > 60) msgs.removeAt(0)
            save()
        }
        listeners.forEach { it(m) }
    }

    @Synchronized fun clear() { msgs.clear(); save() }

    private fun save() {
        val a = JSONArray()
        for (m in msgs) a.put(JSONObject().put("u", m.fromUser).put("t", m.text).put("ts", m.time))
        prefs?.edit()?.putString("msgs", a.toString())?.apply()
    }

    fun listen(l: (Msg) -> Unit) { listeners.add(l) }
    fun unlisten(l: (Msg) -> Unit) { listeners.remove(l) }
}
