package fr.poeme.voix

/**
 * Correction prudente du texte « guidé » de Vosk à partir de ses autres hypothèses (n-best).
 *
 * Constats sur les enregistrements de Cédric :
 *  - Vosk découpe l'audio en segments, et un petit mot dit juste avant une coupure peut manquer dans la
 *    meilleure hypothèse tout en figurant, en fin de segment, dans une hypothèse presque aussi probable
 *    (« et » de « qui tonne et qui roule »).
 *  - « Dieu » était reconnu « de », mais « dieu » apparaissait dans une hypothèse proche.
 *  - un petit mot grammatical peut aussi manquer au milieu d'un segment (« où » de « à l'heure où blanchit »)
 *    alors qu'une hypothèse un peu moins probable le contient.
 *
 * Règles, volontairement étroites pour ne pas masquer une vraie faute :
 *  - insertion en fin de segment : petit mot grammatical, hypothèse à moins de DELTA de la meilleure ;
 *  - insertion au milieu d'un segment : petit mot grammatical, hypothèse à moins de DELTA_MID ; elle n'est
 *    gardée que si la comparaison avec le poème ne la compte pas « en trop » (voir dropUnsupportedInsertions) ;
 *  - remplacement : seulement si le mot entendu est un petit mot grammatical, si le mot proposé commence par
 *    la même lettre et lui est proche orthographiquement (« de » -> « dieu »), hypothèse à moins de DELTA.
 * Un mot de contenu remplacé (« grelot » -> « plafond », « dort » -> « mort ») n'est jamais rétabli.
 */
object GuidedRepair {
    const val DELTA = 1.3
    const val DELTA_MID = 2.1
    const val MAX_ALTERNATIVES = 8

    private val FUNC = setOf(
        "et", "de", "le", "la", "les", "l", "d", "un", "une", "des", "du", "au", "aux", "ou", "où", "que", "qu",
        "qui", "ce", "se", "sa", "son", "ses", "ces", "en", "y", "on", "ne", "n", "je", "tu", "il", "elle", "ils",
        "elles", "me", "te", "nous", "vous", "leur", "leurs", "mon", "ma", "mes", "ton", "ta", "tes", "dans",
        "à", "a", "est", "c", "s", "m", "t",
    )

    private fun key(w: String) = w.lowercase().replace('’', '\'').trim('\'')

    fun isFunc(w: String): Boolean {
        val k = key(w)
        if (k in FUNC) return true
        if (k.contains('\'')) {
            val head = k.substringBefore('\'')
            if (head in FUNC) return true
        }
        return false
    }

    private fun lev(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val t = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = t
            }
        }
        return dp[b.length]
    }

    fun close(a0: String, b0: String): Boolean {
        val a = key(a0).replace("'", "")
        val b = key(b0).replace("'", "")
        if (a.isEmpty() || b.isEmpty() || a[0] != b[0]) return false
        return lev(a, b) <= maxOf(2, b.length / 3)
    }

    /** Hypothèse d'un segment. words = mots ; starts/ends = temps (s) si disponibles. */
    class Alt(val score: Double, val words: List<String>, val starts: DoubleArray? = null, val ends: DoubleArray? = null)

    /** Mot du texte guidé, avec son temps et s'il a été ajouté par la correction. */
    class Tok(val word: String, var start: Double, var end: Double, val inserted: Boolean = false)

    private data class Edit(val delta: Double, val kind: Int, val pos: Int, val words: List<String>)

    fun repairSegment(altsIn: List<Alt>, log: MutableList<String>? = null): List<Tok> {
        // comme VoskEngine : un segment dont la meilleure hypothèse est vide est ignoré
        val alts = altsIn.sortedByDescending { it.score }
        if (alts.isEmpty() || alts[0].words.isEmpty()) return emptyList()
        val best = alts[0]
        val inserts = HashMap<Int, List<String>>()
        val replaces = HashMap<Int, String>()
        val edits = ArrayList<Edit>()
        for (alt in alts.drop(1)) {
            val d = best.score - alt.score
            if (d > maxOf(DELTA, DELTA_MID)) continue
            for (op in diff(best.words, alt.words)) {
                if (d > DELTA && op.kind != 'i') continue
                val src = best.words.subList(op.a1, op.a2)
                val dst = alt.words.subList(op.b1, op.b2)
                val endIns = op.a1 == best.words.size && d <= DELTA
                val midIns = op.a1 > 0 && op.a1 < best.words.size && d <= DELTA_MID
                if (op.kind == 'i' && (endIns || midIns) && dst.all { isFunc(it) && it != "[unk]" }) {
                    edits.add(Edit(d, 1, op.a1, dst.toList()))
                } else if (op.kind == 'r' && src.size == 1 && dst.size == 1 && isFunc(src[0]) && dst[0] != "[unk]" && close(src[0], dst[0])) {
                    edits.add(Edit(d, 2, op.a1, listOf(src[0], dst[0])))
                }
            }
        }
        edits.sortBy { it.delta }
        for (e in edits) {
            if (e.kind == 1) {
                if (inserts.containsKey(e.pos)) continue
                inserts[e.pos] = e.words
                log?.add("ajout « " + e.words.joinToString(" ") + " » (écart " + String.format(java.util.Locale.FRANCE, "%.1f", e.delta) + ")")
            } else {
                if (replaces.containsKey(e.pos)) continue
                replaces[e.pos] = e.words[1]
                log?.add("« " + e.words[0] + " » relu « " + e.words[1] + " » (écart " + String.format(java.util.Locale.FRANCE, "%.1f", e.delta) + ")")
            }
        }
        fun st(i: Int) = best.starts?.getOrNull(i) ?: -1.0
        fun en(i: Int) = best.ends?.getOrNull(i) ?: -1.0
        val out = ArrayList<Tok>()
        for ((i, w) in best.words.withIndex()) {
            inserts[i]?.let { ins ->
                // temps du mot ajouté : entre le mot précédent et le suivant
                val a = if (i > 0) en(i - 1) else st(i)
                val b = st(i)
                for (x in ins) out.add(Tok(x, a, b, inserted = true))
            }
            out.add(Tok(replaces[i] ?: w, st(i), en(i)))
        }
        inserts[best.words.size]?.let { ins ->
            val a = en(best.words.size - 1)
            for (x in ins) out.add(Tok(x, a, a, inserted = true))
        }
        return out
    }

    private class Op(val kind: Char, val a1: Int, val a2: Int, val b1: Int, val b2: Int)

    /** Diff façon difflib : blocs communs les plus longs, récursivement. */
    private fun diff(a: List<String>, b: List<String>): List<Op> {
        val ops = ArrayList<Op>()
        fun rec(a1: Int, a2: Int, b1: Int, b2: Int) {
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
            if (bestLen == 0) {
                if (a1 < a2 && b1 < b2) ops.add(Op('r', a1, a2, b1, b2))
                else if (a1 < a2) ops.add(Op('d', a1, a2, b1, b2))
                else if (b1 < b2) ops.add(Op('i', a1, a2, b1, b2))
                return
            }
            rec(a1, bi, b1, bj)
            ops.add(Op('e', bi, bi + bestLen, bj, bj + bestLen))
            rec(bi + bestLen, a2, bj + bestLen, b2)
        }
        rec(0, a.size, 0, b.size)
        return ops.filter { it.kind != 'e' }
    }

    fun repair(segments: List<List<Alt>>, log: MutableList<String>? = null): List<Tok> =
        segments.flatMap { repairSegment(it, log) }

    fun text(toks: List<Tok>): String = toks.joinToString(" ") { it.word }.replace("[unk]", "motinconnu").trim()

    /**
     * Retire les mots ajoutés par la correction quand la comparaison avec le poème ne les attend pas :
     * s'ils apparaissent « en trop », ou s'ils remplacent un mot du poème (« indolents » entendu « leurs »).
     */
    fun dropUnsupportedInsertions(lines: List<String>, toks: List<Tok>, log: MutableList<String>? = null): List<Tok> {
        if (toks.none { it.inserted }) return toks
        val alignTokens = ArrayList<String>()
        val owner = ArrayList<Int>()
        toks.forEachIndexed { i, t ->
            for (p in TextNorm.splitWords(if (t.word == "[unk]") "motinconnu" else t.word)) { alignTokens.add(p); owner.add(i) }
        }
        val res = Aligner.align(lines, alignTokens.joinToString(" "))
        val bad = HashSet<String>()
        for (w in res.words) {
            bad.addAll(w.extraBefore)
            if (w.state == WordState.WRONG) bad.addAll(w.heard)
        }
        bad.addAll(res.extraEnd)
        val drop = HashSet<Int>()
        toks.forEachIndexed { i, t ->
            if (t.inserted && TextNorm.splitWords(t.word).any { it in bad }) drop.add(i)
        }
        if (drop.isEmpty()) return toks
        for (i in drop) log?.add("ajout « " + toks[i].word + " » retiré : le poème ne l'attend pas ici")
        return toks.filterIndexed { i, _ -> i !in drop }
    }
}
