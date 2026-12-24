package fr.poeme.voix

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Attempt(
    val time: Long,
    val poemId: String,
    val poemTitle: String,
    val method: String,   // "android" ou "vosk"
    val biasing: Boolean,
    val transcript: String,
    val durationMs: Long,
    val correct: Int,
    val wrong: Int,
    val missing: Int,
    val extra: Int,
    val total: Int,
)

object History {
    private const val PREF = "essais"
    private const val MAX = 12

    fun load(ctx: Context): MutableList<Attempt> {
        val s = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("liste", "[]") ?: "[]"
        val arr = JSONArray(s)
        val out = mutableListOf<Attempt>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                Attempt(
                    o.optLong("time"), o.optString("poemId"), o.optString("poemTitle"), o.optString("method"),
                    o.optBoolean("biasing"), o.optString("transcript"), o.optLong("durationMs"),
                    o.optInt("correct"), o.optInt("wrong"), o.optInt("missing"), o.optInt("extra"), o.optInt("total"),
                )
            )
        }
        return out
    }

    fun add(ctx: Context, a: Attempt) {
        val list = load(ctx)
        list.add(0, a)
        while (list.size > MAX) list.removeAt(list.size - 1)
        save(ctx, list)
    }

    fun clear(ctx: Context) = save(ctx, emptyList())

    private fun save(ctx: Context, list: List<Attempt>) {
        val arr = JSONArray()
        for (a in list) {
            arr.put(JSONObject().apply {
                put("time", a.time); put("poemId", a.poemId); put("poemTitle", a.poemTitle)
                put("method", a.method); put("biasing", a.biasing); put("transcript", a.transcript)
                put("durationMs", a.durationMs); put("correct", a.correct); put("wrong", a.wrong)
                put("missing", a.missing); put("extra", a.extra); put("total", a.total)
            })
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("liste", arr.toString()).apply()
    }
}

data class Poem(val id: String, val title: String, val author: String, val source: String, val lines: List<String>)

object Poems {
    fun load(ctx: Context): List<Poem> {
        val txt = ctx.assets.open("poems.json").bufferedReader().use { it.readText() }
        val arr = JSONArray(txt)
        val out = mutableListOf<Poem>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val ls = o.getJSONArray("lines")
            out.add(Poem(o.getString("id"), o.getString("title"), o.getString("author"), o.optString("source"),
                (0 until ls.length()).map { ls.getString(it) }))
        }
        return out
    }
}
