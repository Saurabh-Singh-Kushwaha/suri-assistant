package app.suri.assistant

import android.content.Context

/** The phone-side home of [Memory] (stored in app-private preferences). */
object MemStore {
    private var mem: Memory? = null

    @Synchronized
    fun get(ctx: Context): Memory {
        mem?.let { return it }
        val prefs = ctx.applicationContext.getSharedPreferences("suri_memory", Context.MODE_PRIVATE)
        val m = Memory(prefs.getString("data", null)) { json ->
            prefs.edit().putString("data", json).apply()
        }
        mem = m
        return m
    }
}
