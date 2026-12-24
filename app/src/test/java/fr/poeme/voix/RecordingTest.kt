package fr.poeme.voix

import org.junit.Test
import java.io.File

class RecordingTest {
    @Test fun baseline() {
        val arr = org.json.JSONArray(File("src/main/assets/poems.json").readText())
        val ls = arr.getJSONObject(0).getJSONArray("lines")
        val lines = (0 until ls.length()).map { ls.getString(it) }
        val dir = File("/workspace/poeme-voix/testaudio")
        val files = dir.listFiles { f -> f.name.endsWith(".hyp.txt") } ?: emptyArray()
        for (f in files.sortedBy { it.name }) {
            val t = f.readText().trim()
            val r = Aligner.align(lines, t)
            val sb = StringBuilder()
            for (w in r.words) {
                if (w.extraBefore.isNotEmpty()) sb.append("[" + w.extraBefore.joinToString(" ") + "] ")
                sb.append(when (w.state) { WordState.WRONG -> "<" + w.core + ">"; WordState.MISSING -> "_" + w.core + "_"; else -> w.core })
                sb.append(if (w.after.contains('\n')) "\n" else " ")
            }
            println("=== " + f.name + " justes=${r.correct} faux=${r.wrong} oubliés=${r.missing} en trop=${r.extra} nonrecités=${r.notRecited} évalués=${r.evaluated} total=${r.total}")
            println(sb.toString())
            val flags = ArrayList<String>()
            for (w in r.words) {
                if (w.state == WordState.WRONG || w.state == WordState.MISSING) flags.add(w.core + (if (w.state == WordState.MISSING) "(oublié)" else "(faux)"))
                if (w.extraBefore.isNotEmpty()) flags.add("[" + w.extraBefore.joinToString(" ") + "]")
            }
            if (!r.extraEnd.isNullOrEmpty()) flags.add("[fin: " + r.extraEnd!!.joinToString(" ") + "]")
            println("SIGNALÉS: " + flags.joinToString(", "))
        }
    }
}
