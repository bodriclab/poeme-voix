package fr.poeme.voix

/**
 * Petites fautes sur les mots grammaticaux (articles, déterminants, pronoms : « ta » dit « tes »,
 * « des » dit « les », « du » dit « de »). Le mode guidé oblige Vosk à choisir le mot du poème, et la
 * transcription libre entend souvent mal ces petits mots, avec une confiance faible.
 *
 * Deux indices supplémentaires :
 *  - un troisième décodage « variantes » : la grammaire contient le poème, plus une phrase par mot
 *    grammatical remplacé par un autre mot grammatical (« ... sur tes tombe ... »). Si ce décodage
 *    choisit la variante, le mot du poème est remplacé par elle et la comparaison le signale faux ;
 *  - la transcription libre, seulement si elle entend un autre mot grammatical avec une confiance
 *    d'au moins FREE_CONF, si ce mot ne se prononce pas comme celui du poème (« et » / « est »,
 *    « leur » / « leurs ») et si le décodage variantes n'est pas sûr du mot du poème (confiance < VAR_SURE).
 */
object FuncCheck {
    const val FREE_CONF = 0.90
    const val FREE_CONF_UNSURE = 0.55
    const val VAR_SURE = 0.72

    private val FUNC = setOf(
        "et", "de", "le", "la", "les", "un", "une", "des", "du", "au", "aux", "ou", "où", "que", "qui", "ce",
        "se", "sa", "son", "ses", "ces", "en", "on", "je", "tu", "il", "elle", "ils", "elles", "me", "te",
        "nous", "vous", "leur", "leurs", "mon", "ma", "mes", "ton", "ta", "tes", "dans", "à", "a", "est",
        "sur", "cet", "cette", "lui", "notre", "nos", "votre", "vos", "ne", "y",
    )

    /** Mots grammaticaux proposés à la place d'un mot grammatical du poème, dans la grammaire variantes. */
    val VARIANTS = listOf(
        "le", "la", "les", "un", "une", "des", "du", "de", "au", "aux", "son", "sa", "ses", "leur", "leurs",
        "ce", "cet", "cette", "ces", "mon", "ma", "mes", "ton", "ta", "tes", "notre", "nos", "votre", "vos",
        "il", "elle", "ils", "elles", "je", "tu", "nous", "vous", "on", "me", "te", "se", "lui", "et", "ou",
        "où", "ne", "que", "qui", "en", "y", "à", "dans", "sur",
    )

    /** Groupes de mots grammaticaux qui se prononcent pareil : une différence entre eux n'est pas une faute audible. */
    private val HOMOPHONES = listOf(
        setOf("et", "est", "es", "ai"), setOf("ces", "ses", "s'est", "c'est"), setOf("leur", "leurs"),
        setOf("a", "à"), setOf("ou", "où"), setOf("ce", "se"), setOf("on", "ont"), setOf("son", "sont"),
        setOf("la", "là"), setOf("du", "dû"), setOf("sur", "sûr"), setOf("peut", "peu"), setOf("quel", "quelle", "quels", "quelles"),
        setOf("quand", "quant", "qu'en"), setOf("sans", "s'en", "sang", "cent"), setOf("dans", "d'en"), setOf("mes", "mais"),
        setOf("ces", "ses", "sait", "sais"), setOf("tout", "tous"), setOf("près", "prêt"),
    )

    private fun norm(w: String) = w.lowercase().replace('’', '\'').trim('\'')
    private fun base(w: String): String {
        val k = norm(w)
        return if ('\'' in k) k.substringAfter('\'') else k
    }

    fun isFunc(w: String): Boolean = norm(w) in FUNC

    fun sameSound(a: String, b: String): Boolean {
        val x = norm(a); val y = norm(b)
        if (x == y) return true
        return HOMOPHONES.any { x in it && y in it }
    }

    private fun ov(a0: Double, a1: Double, b0: Double, b1: Double) = maxOf(0.0, minOf(a1, b1) - maxOf(a0, b0))

    /** Mots qui recouvrent la position du mot guidé. */
    private fun cover(g: GuidedRepair.Tok, words: List<FreeCheck.FreeWord>): List<FreeCheck.FreeWord> {
        val d = maxOf(1e-3, g.end - g.start)
        return words.filter {
            val o = ov(g.start, g.end, it.start, it.end)
            o >= 0.5 * d || (o > 0.02 && o >= 0.5 * maxOf(1e-3, it.end - it.start))
        }
    }

    private fun k(w: String) = norm(w).replace("'", "")

    /**
     * Appariement du texte guidé et du décodage variantes : pour chaque mot guidé, le mot variantes qui lui
     * correspond (même mot), ou, dans un bloc remplacé, le mot variantes de même rang, ou "" si le bloc
     * variantes est plus court (mot omis).
     */
    private fun pairVariant(g: List<String>, v: List<String>): Array<String?> {
        val res = arrayOfNulls<String>(g.size)
        val sm = Array(g.size + 1) { IntArray(v.size + 1) }
        for (i in g.indices.reversed()) for (j in v.indices.reversed()) {
            sm[i][j] = if (k(g[i]) == k(v[j])) sm[i + 1][j + 1] + 1 else maxOf(sm[i + 1][j], sm[i][j + 1])
        }
        var i = 0; var j = 0
        val blocks = ArrayList<Pair<IntRange, IntRange>>()
        var bs = -1; var bj = -1
        fun closeBlock(ei: Int, ej: Int) {
            if (bs >= 0) { blocks.add(Pair(bs until ei, bj until ej)); bs = -1 }
        }
        while (i < g.size && j < v.size) {
            if (k(g[i]) == k(v[j])) { closeBlock(i, j); res[i] = v[j]; i++; j++ }
            else {
                if (bs < 0) { bs = i; bj = j }
                if (sm[i + 1][j] >= sm[i][j + 1]) i++ else j++
            }
        }
        if (i < g.size || j < v.size) {
            if (bs < 0) { bs = i; bj = j }
            i = g.size; j = v.size
        }
        closeBlock(i, j)
        for ((gr, vr) in blocks) {
            val vw = vr.map { v[it] }
            for ((n, gi) in gr.withIndex()) res[gi] = if (n < vw.size) vw[n] else ""
        }
        return res
    }

    fun apply(
        toks: List<GuidedRepair.Tok>,
        variant: List<FreeCheck.FreeWord>,
        free: List<FreeCheck.FreeWord>,
        log: MutableList<String>? = null,
    ): List<GuidedRepair.Tok> {
        val out = ArrayList<GuidedRepair.Tok>()
        val paired = if (variant.isEmpty()) null else pairVariant(toks.map { it.word }, variant.map { it.word })
        for ((idx, g) in toks.withIndex()) {
            val w = norm(g.word)
            var replaced: String? = null
            if (isFunc(w) && !g.inserted && g.start >= 0) {
                val pv = paired?.get(idx)
                val vConf = variant.firstOrNull { pv != null && norm(it.word) == norm(pv) }
                if (pv != null && pv.isNotEmpty() && isFunc(pv) && !sameSound(pv, w)) {
                    replaced = norm(pv)
                    log?.add("« " + w + " » guidé, mais le décodage variantes entend « " + replaced + " »")
                } else {
                    val variantSure = paired == null || (pv != null && sameSound(pv, w) && (vConf?.conf ?: 1.0) >= VAR_SURE)
                    run {
                        val fw = cover(g, free)
                        val fSame = fw.any { sameSound(base(it.word), w) }
                        val minConf = if (variantSure) FREE_CONF else FREE_CONF_UNSURE
                        val fDiff = fw.firstOrNull { isFunc(it.word) && !sameSound(it.word, w) && it.conf >= minConf }
                        if (!fSame && fDiff != null) {
                            replaced = norm(fDiff.word)
                            log?.add("« " + w + " » guidé, mais la transcription libre entend « " + replaced + " »")
                        }
                    }
                }
            }
            if (replaced == null && isFunc(w) && !g.inserted && paired?.get(idx) == "") {
                log?.add("（omis） " + w)
                continue
            }
            if (replaced != null) out.add(GuidedRepair.Tok(replaced, g.start, g.end)) else out.add(g)
        }
        return out
    }
}
