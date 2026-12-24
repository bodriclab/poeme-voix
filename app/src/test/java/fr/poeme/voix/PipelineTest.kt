package fr.poeme.voix

import org.json.JSONObject
import org.junit.Test
import java.io.File

class PipelineTest {
    private fun guidedSegs(f: File): List<List<GuidedRepair.Alt>> {
        val arr = org.json.JSONArray(f.readText())
        val segs = ArrayList<List<GuidedRepair.Alt>>()
        for (s in 0 until arr.length()) {
            val alts = arr.getJSONObject(s).optJSONArray("alternatives") ?: continue
            val list = ArrayList<GuidedRepair.Alt>()
            for (k in 0 until alts.length()) {
                val a = alts.getJSONObject(k)
                val t = a.optString("text").trim()
                val ws = if (t.isEmpty()) emptyList() else t.split(Regex("\\s+"))
                var starts: DoubleArray? = null; var ends: DoubleArray? = null
                val res = a.optJSONArray("result")
                if (res != null && res.length() == ws.size) {
                    starts = DoubleArray(ws.size) { res.getJSONObject(it).optDouble("start", -1.0) }
                    ends = DoubleArray(ws.size) { res.getJSONObject(it).optDouble("end", -1.0) }
                }
                list.add(GuidedRepair.Alt(a.optDouble("confidence", 0.0), ws, starts, ends))
            }
            segs.add(list)
        }
        return segs
    }

    private fun freeWords(f: File): List<FreeCheck.FreeWord> {
        if (!f.exists()) return emptyList()
        val arr = org.json.JSONArray(f.readText())
        return (0 until arr.length()).map { val w = arr.getJSONObject(it); FreeCheck.FreeWord(w.getString("word"), w.optDouble("conf", 0.0), w.getDouble("start"), w.getDouble("end")) }
    }

    private fun flags(r: AlignmentResult): String {
        val flags = ArrayList<String>()
        for (w in r.words) {
            if (w.extraBefore.isNotEmpty()) flags.add("[" + w.extraBefore.joinToString(" ") + "]")
            if (w.state == WordState.WRONG || w.state == WordState.MISSING) flags.add(w.core + if (w.state == WordState.MISSING) "(oublié)" else "(faux:" + w.heard.joinToString(" ") + ")")
            if (w.state == WordState.UNCHECKED) flags.add(w.core + "(non vérifiable)")
        }
        if (r.extraEnd.isNotEmpty()) flags.add("[fin: " + r.extraEnd.joinToString(" ") + "]")
        return flags.joinToString(", ")
    }

    @Test fun pipeline() {
        val arr = org.json.JSONArray(File("src/main/assets/poems.json").readText())
        val dir = File("/workspace/poeme-voix/testaudio")
        val list = File(dir, "pipeline_list.txt")
        if (!list.exists()) return
        for (line in list.readLines()) {
            if (line.isBlank()) continue
            val parts = line.trim().split(" ")
            val pi = parts[0].toInt(); val name = parts[1]
            val p = arr.getJSONObject(pi)
            val ls = p.getJSONArray("lines")
            val lines = (0 until ls.length()).map { ls.getString(it) }
            val segs = guidedSegs(File(dir, name + "_split_nb.json"))
            val log = ArrayList<String>()
            var toks = GuidedRepair.repair(segs, log)
            val raw = segs.mapNotNull { s -> s.maxByOrNull { a -> a.score } }.flatMap { it.words }.joinToString(" ").replace("[unk]", "motinconnu")
            val r0 = VocabCheck.apply(Aligner.align(lines, raw))
            toks = FreeCheck.apply(toks, freeWords(File(dir, name + "_free.json")), log)
            toks = GuidedRepair.dropUnsupportedInsertions(lines, toks, log)
            val vf = File(dir, "s013/" + name.removePrefix("z_") + "_var.json")
            if (vf.exists()) toks = FuncCheck.apply(toks, freeWords(vf), freeWords(File(dir, name + "_free.json")), log)
            val txt = GuidedRepair.text(toks)
            val r = VocabCheck.apply(Aligner.align(lines, txt))
            println("=== " + name + " [" + p.getString("title") + "]")
            println("  0.1.1-like (guidé brut + hors vocabulaire) justes=" + r0.correct + " faux=" + r0.wrong + " oubliés=" + r0.missing + " en trop=" + r0.extra + " | " + flags(r0))
            println("  nouveau justes=" + r.correct + " faux=" + r.wrong + " oubliés=" + r.missing + " en trop=" + r.extra + " évalués=" + r.evaluated + " | " + flags(r))
            println("  texte: " + txt)
            println("  journal: " + log.joinToString("; "))
        }
    }
}
