package fr.poeme.voix

/**
 * Le mode guidé oblige Vosk à choisir parmi les mots du poème : il peut donc « entendre » le mot du poème
 * alors qu'un autre mot a été dit. Constat : dans « Demain, dès l'aube », « un bouquet de houx » a été
 * récité autrement, la transcription libre a entendu « à l'eau tiède », mais le mode guidé a rendu
 * « un bouquet ».
 *
 * Contrôle : pour un mot de contenu que le mode guidé a reconnu comme le mot du poème, on regarde ce que
 * la transcription libre a entendu au même moment. Si elle a entendu, avec une confiance très élevée
 * (>= 0,95), un mot de contenu phonétiquement très différent, et qu'aucun mot libre voisin ne ressemble
 * au mot du poème ni à ses voisins, le mot guidé est remplacé par ce qu'a entendu la transcription libre,
 * et la comparaison avec le poème le signale alors comme faux.
 *
 * Seuils choisis sur les trois enregistrements de Cédric : à 0,90, « courbé » (entendu « combler »)
 * serait signalé à tort.
 */
object FreeCheck {
    const val CONF_MIN = 0.95
    const val SIM_MAX = 0.5
    const val SUPPORT = 0.6

    class FreeWord(val word: String, val conf: Double, val start: Double, val end: Double)

    private val FUNC = setOf(
        "et", "de", "le", "la", "les", "l", "d", "un", "une", "des", "du", "au", "aux", "ou", "où", "que", "qu",
        "qui", "ce", "se", "sa", "son", "ses", "ces", "en", "y", "on", "ne", "n", "je", "tu", "il", "elle", "ils",
        "elles", "me", "te", "nous", "vous", "leur", "leurs", "mon", "ma", "mes", "ton", "ta", "tes", "dans",
        "à", "a", "est", "c", "s", "m", "t", "j",
    )

    fun isFunc(w: String): Boolean {
        val k = w.lowercase().replace('’', '\'').trim('\'')
        if (k in FUNC) return true
        if (k.contains('\'') && k.substringBefore('\'') in FUNC) return true
        return false
    }

    /** Transcription phonétique approximative, suffisante pour comparer deux mots. */
    fun phon(word: String): String {
        var w = word.lowercase().replace('’', '\'').replace("-", "")
        w = w.replace(Regex("^(l|d|j|m|t|s|n|c|qu)'"), "")
        w = w.replace("'", "")
        val rep = listOf(
            "eau" to "o", "au" to "o", "ou" to "u", "oi" to "wa", "ai" to "e", "ei" to "e", "ein" to "5", "ain" to "5",
            "ph" to "f", "ch" to "S", "gn" to "N", "qu" to "k",
        )
        for ((a, b) in rep) w = w.replace(a, b)
        w = w.replace(Regex("c(?=[eiy])"), "s").replace("c", "k").replace("ç", "s")
        w = w.replace("gu", "g").replace("h", "").replace("y", "i")
        w = w.replace(Regex("[èéêë]"), "e").replace(Regex("[àâ]"), "a").replace(Regex("[îï]"), "i")
            .replace("ô", "o").replace(Regex("[ûù]"), "u").replace("œ", "e")
        w = w.replace(Regex("[ae]n(?![aeiouyn])"), "5").replace(Regex("on(?![aeiouyn])"), "6")
        w = w.replace(Regex("(.)\\1+"), "$1")
        if (w.length > 3) w = w.replace(Regex("[estdxzpg]+$"), "")
        return w
    }

    fun sim(a: String, b: String): Double {
        val pa = phon(a); val pb = phon(b)
        if (pa.isEmpty() || pb.isEmpty()) return 0.0
        return ratio(pa, pb)
    }

    /** Ratio de difflib : 2*M / T. */
    private fun ratio(a: String, b: String): Double {
        val m = matches(a, 0, a.length, b, 0, b.length)
        return 2.0 * m / (a.length + b.length)
    }

    private fun matches(a: String, a1: Int, a2: Int, b: String, b1: Int, b2: Int): Int {
        var bestLen = 0; var bi = a1; var bj = b1
        val prev = IntArray(b2 - b1 + 1)
        for (i in a1 until a2) {
            var diag = 0
            for (j in b1 until b2) {
                val tmp = prev[j - b1 + 1]
                if (a[i] == b[j]) {
                    prev[j - b1 + 1] = diag + 1
                    if (prev[j - b1 + 1] > bestLen) { bestLen = prev[j - b1 + 1]; bi = i - bestLen + 1; bj = j - bestLen + 1 }
                } else prev[j - b1 + 1] = 0
                diag = tmp
            }
        }
        if (bestLen == 0) return 0
        return bestLen + matches(a, a1, bi, b, b1, bj) + matches(a, bi + bestLen, a2, b, bj + bestLen, b2)
    }

    private fun ov(a0: Double, a1: Double, b0: Double, b1: Double) = maxOf(0.0, minOf(a1, b1) - maxOf(a0, b0))

    fun apply(toks: List<GuidedRepair.Tok>, free: List<FreeWord>, log: MutableList<String>? = null): List<GuidedRepair.Tok> {
        if (free.isEmpty()) return toks
        val out = ArrayList<GuidedRepair.Tok>()
        val n = toks.size
        for (i in 0 until n) {
            val g = toks[i]
            val w = g.word
            var replaced: String? = null
            if (w != "[unk]" && !g.inserted && g.start >= 0 && !isFunc(w) && phon(w).length >= 2) {
                val dur = maxOf(1e-3, g.end - g.start)
                val ovw = free.filter {
                    val o = ov(g.start, g.end, it.start, it.end)
                    o > 0.03 && o >= 0.5 * maxOf(1e-3, it.end - it.start)
                }
                if (ovw.isNotEmpty()) {
                    val best = (ovw.map { sim(w, it.word) } + sim(w, ovw.joinToString("") { it.word })).max()
                    val strong = ovw.filter { it.conf >= CONF_MIN && !isFunc(it.word) }
                    if (best < SIM_MAX && strong.isNotEmpty()) {
                        val lo = toks[maxOf(0, i - 2)].start - 0.05
                        val hi = toks[minOf(n - 1, i + 2)].end + 0.05
                        val near = free.filter { ov(lo, hi, it.start, it.end) > 0.02 }
                        val sup = (near.map { sim(w, it.word) } + 0.0).max()
                        var expl = false
                        for (x in strong) {
                            for (k in maxOf(0, i - 2) until minOf(n, i + 3)) {
                                if (k != i && sim(toks[k].word, x.word) >= SUPPORT) expl = true
                            }
                            for (k in maxOf(0, i - 2) until minOf(n - 1, i + 2)) {
                                if (sim(toks[k].word + toks[k + 1].word, x.word) >= SUPPORT) expl = true
                            }
                        }
                        if (sup < SUPPORT && !expl) {
                            replaced = ovw.joinToString("") { it.word }
                            log?.add("« " + w + " » guidé, mais la transcription libre entend « " + ovw.joinToString(" ") { it.word } + " »")
                        }
                    }
                }
            }
            if (replaced == null && w != "[unk]" && !g.inserted && g.start >= 0 && !isFunc(w) && phon(w).length >= 3) {
                // mot composé entendu à la place du mot du poème : « fleur » -> « chou-fleur »
                val pw = phon(w)
                for (x in free) {
                    if ('-' !in x.word || x.conf < 0.5) continue
                    if (ov(g.start, g.end, x.start, x.end) < 0.5 * maxOf(1e-3, g.end - g.start)) continue
                    val last = phon(x.word.substringAfterLast('-'))
                    if (last == pw && phon(x.word) != pw) {
                        replaced = x.word.replace("-", "")
                        log?.add("« " + w + " » guidé, mais la transcription libre entend « " + x.word + " »")
                        break
                    }
                }
            }
            if (replaced != null) out.add(GuidedRepair.Tok(replaced, g.start, g.end)) else out.add(g)
        }
        return out
    }
}
