package fr.poeme.voix

import org.junit.Test
import java.io.File

class MultiPoemTest {
    @Test fun score() {
        val arr = org.json.JSONArray(File("src/main/assets/poems.json").readText())
        val dir = File("/workspace/poeme-voix/testaudio")
        val list = File(dir, "score_list.txt")
        if (!list.exists()) return
        for (line in list.readLines()) {
            if (line.isBlank()) continue
            val (pi, name) = line.trim().split(" ")
            val p = arr.getJSONObject(pi.toInt())
            val ls = p.getJSONArray("lines")
            val lines = (0 until ls.length()).map { ls.getString(it) }
            val f = File(dir, name)
            if (!f.exists()) { println("missing " + name); continue }
            val t = f.readText().trim()
            val r = Aligner.align(lines, t)
            val flags = ArrayList<String>()
            for (w in r.words) {
                if (w.extraBefore.isNotEmpty()) flags.add("[" + w.extraBefore.joinToString(" ") + "]")
                if (w.state == WordState.WRONG || w.state == WordState.MISSING) flags.add(w.core + if (w.state == WordState.MISSING) "(oublié)" else "(faux:" + w.heard.joinToString(" ") + ")")
            }
            if (r.extraEnd.isNotEmpty()) flags.add("[fin: " + r.extraEnd.joinToString(" ") + "]")
            println("=== " + name + " [" + p.getString("title") + "] justes=" + r.correct + " faux=" + r.wrong + " oubliés=" + r.missing + " en trop=" + r.extra + " évalués=" + r.evaluated + " nonrécités=" + r.notRecited)
            println("    SIGNALÉS: " + flags.joinToString(", "))
        }
    }
}
