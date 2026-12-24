package fr.poeme.voix

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** État d'un mot du poème après comparaison. */
enum class WordState { CORRECT, WRONG, MISSING, PENDING, NOT_RECITED, UNCHECKED }

/** Un mot du poème tel qu'affiché, avec sa ponctuation autour. */
class PoemWord(val index: Int, val line: Int, val before: String, val core: String, val after: String) {
    var state: WordState = WordState.PENDING
    /** Mots entendus à la place (pour un mot faux). */
    var heard: MutableList<String> = mutableListOf()
    /** Mots entendus en trop juste avant ce mot. */
    var extraBefore: MutableList<String> = mutableListOf()
}

class AlignmentResult(
    val words: List<PoemWord>,
    val extraEnd: List<String>,
    val correct: Int,
    val wrong: Int,
    val missing: Int,
    val extra: Int,
    val notRecited: Int = 0,
) {
    val total: Int get() = words.size
    /** Mots du poème jusqu'à l'arrêt (hors partie non récitée). */
    val evaluated: Int get() = total - notRecited
}

object TextNorm {
    private val elisionPrefixes = setOf("l", "d", "j", "m", "t", "s", "n", "c", "qu", "jusqu", "lorsqu", "puisqu", "quoiqu")

    /** Minuscules, sans accents, apostrophes unifiées, ligatures dépliées. */
    fun fold(s: String): String {
        var t = s.lowercase().replace('’', '\'').replace('‘', '\'').replace('ʼ', '\'')
        t = t.replace("œ", "oe").replace("æ", "ae")
        t = Normalizer.normalize(t, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        return t
    }

    fun isWordChar(c: Char): Boolean = c.isLetter() || c == '\'' || c == '’' || c == '‘' || c == 'ʼ' || c == '-' || c == '‑'

    /**
     * Découpe un texte en mots. Les traits d'union séparent les mots (porte-plume -> porte, plume),
     * sauf dans les inversions (dit-il, vas-tu, donne-moi, parle-t-il…) qui restent un seul mot.
     */
    fun splitWords(text: String): List<String> {
        val raw = mutableListOf<String>()
        val sb = StringBuilder()
        for (c in text) {
            if (isWordChar(c) || (c.isDigit())) sb.append(c)
            else { if (sb.isNotEmpty()) { raw.add(sb.toString()); sb.clear() } }
        }
        if (sb.isNotEmpty()) raw.add(sb.toString())
        val out = mutableListOf<String>()
        for (tok in raw) {
            val clean = tok.trim('\u0027', '’', '-', '‑')
            if (clean.isEmpty()) continue
            out.addAll(splitHyphen(clean))
        }
        return out
    }

    private val inversionSuffix = setOf(
        "je", "tu", "il", "elle", "on", "nous", "vous", "ils", "elles", "ce", "t", "moi", "toi", "lui", "leur",
        "en", "y", "la", "le", "les", "ci", "la", "moi-meme"
    )

    private fun splitHyphen(tok: String): List<String> {
        if (!tok.contains('-') && !tok.contains('‑')) return listOf(tok)
        val parts = tok.split('-', '‑').filter { it.isNotEmpty() }
        if (parts.size <= 1) return parts
        // inversion ou pronom soudé : on garde le tout comme un mot, la clé ignorera le tiret
        val rest = parts.drop(1).map { fold(it) }
        val inversion = rest.all { it in inversionSuffix || it == "t" } ||
            (rest.size >= 2 && rest[0] == "t")
        return if (inversion) listOf(parts.joinToString("")) else parts
    }

    /** Clé de comparaison d'un mot (élisions conservées, tirets retirés). */
    fun key(word: String): String = fold(word).replace("-", "").replace("‑", "").filter { it.isLetterOrDigit() || it == '\'' }
        .trim('\'')

    /** Si le mot commence par une élision (l', d', qu'…), renvoie la partie après l'apostrophe. */
    fun elisionRest(k: String): String? {
        val i = k.indexOf('\'')
        if (i <= 0 || i == k.length - 1) return null
        val p = k.substring(0, i)
        if (p !in elisionPrefixes) return null
        return k.substring(i + 1).replace("'", "")
    }

    fun noApostrophe(k: String): String = k.replace("'", "")
}

object Homophones {
    // Groupes de mots qui se prononcent pareil (ou presque) et que la reconnaissance confond souvent.
    private val groups: List<List<String>> = listOf(
        listOf("et", "est", "es", "ai", "aie", "aies", "ait", "aient", "hé", "eh"),
        listOf("a", "à", "as", "ah"),
        listOf("ou", "où", "hou"),
        listOf("on", "ont"),
        listOf("son", "sont"),
        listOf("ces", "ses", "s'est", "c'est", "sais", "sait", "s'y"),
        listOf("ce", "se"),
        listOf("sa", "ça"),
        listOf("la", "là", "l'a", "l'as", "las"),
        listOf("la", "l'as"),
        listOf("peu", "peut", "peux"),
        listOf("quand", "quant", "qu'en"),
        listOf("quel", "quelle", "quels", "quelles", "qu'elle", "qu'elles"),
        listOf("leur", "leurs", "l'heure", "l'heur"),
        listOf("dans", "d'en", "dent", "dents"),
        listOf("sans", "s'en", "sang", "cent", "sens", "sent"),
        listOf("tant", "temps", "t'en", "tend", "tends", "taon"),
        listOf("mais", "mes", "met", "mets", "mai"),
        listOf("si", "s'y", "ci"),
        listOf("ni", "n'y", "nid", "nie"),
        listOf("du", "dû"),
        listOf("sur", "sûr", "sure", "sûre"),
        listOf("foi", "fois", "foie"),
        listOf("voie", "voix", "voit", "vois"),
        listOf("conte", "compte", "comte"),
        listOf("vert", "verre", "vers", "ver", "vair"),
        listOf("mer", "mère", "maire"),
        listOf("près", "prêt", "pré"),
        listOf("toi", "toit"),
        listOf("moi", "mois"),
        listOf("soi", "soit", "soie"),
        listOf("cher", "chère", "chair", "chaire"),
        listOf("pair", "paire", "père", "pers"),
        listOf("cour", "cours", "court", "courent"),
        listOf("chant", "champ", "champs"),
        listOf("poing", "point", "points"),
        listOf("fin", "faim"),
        listOf("pain", "pin", "peint"),
        listOf("vin", "vain", "vingt"),
        listOf("saint", "sein", "sain", "ceint", "seing"),
        listOf("dessin", "dessein"),
        listOf("ancre", "encre"),
        listOf("balade", "ballade"),
        listOf("tache", "tâche"),
        listOf("mur", "mûr", "mûre", "mure"),
        listOf("jeune", "jeûne"),
        listOf("notre", "nôtre"),
        listOf("votre", "vôtre"),
        listOf("foret", "forêt", "forêts"),
        listOf("cote", "côte", "côté", "cotte"),
        listOf("pale", "pâle"),
        listOf("chasse", "châsse"),
        listOf("matin", "mâtin"),
        listOf("reine", "rêne", "renne"),
        listOf("pleine", "plaine", "plain"),
        listOf("cygne", "signe"),
        listOf("encor", "encore"),
        listOf("jusque", "jusques"),
        listOf("avec", "avecque", "avecques"),
        listOf("donc", "donques"),
        listOf("haut", "oh", "au", "aux", "eau", "os"),
        listOf("oh", "ô", "ho"),
        listOf("quelque", "quelques"),
        listOf("tout", "tous"),
        listOf("peut-être", "peut", "etre"),
        listOf("qu'on", "con"),
        listOf("date", "datte"),
        listOf("voie", "voix"),
        listOf("porc", "port", "pore"),
        listOf("chœur", "cœur"),
        listOf("hors", "or"),
        listOf("près", "pré"),
        listOf("chant", "champs"),
        listOf("saut", "sceau", "seau", "sot"),
        listOf("pot", "peau"),
        listOf("parti", "partie"),
        listOf("dit", "dis", "dix"),
        listOf("lit", "lis"),
        listOf("pris", "prix", "prit"),
        listOf("mis", "mit", "mie"),
        listOf("fut", "fût", "fus"),
        listOf("cru", "crû", "crus"),
        listOf("mur", "murs", "mûr"),
        listOf("leur", "leurre"),
        listOf("s'en", "sans"),
        listOf("qu'il", "quille"),
        listOf("l'on", "long", "l'ont"),
        listOf("dont", "don"),
        listOf("mon", "mont", "monts"),
        listOf("ton", "thon", "tons", "tond"),
        listOf("vaine", "veine", "vaine"),
        listOf("canevas"),
    )

    private val index: Map<String, Set<Int>> by lazy {
        val m = HashMap<String, MutableSet<Int>>()
        groups.forEachIndexed { gi, g ->
            for (w in g) m.getOrPut(TextNorm.key(w)) { mutableSetOf() }.add(gi)
        }
        m
    }

    fun sameGroup(a: String, b: String): Boolean {
        val ga = index[a] ?: return false
        val gb = index[b] ?: return false
        return ga.any { it in gb }
    }
}

object Aligner {
    private const val MATCH = 0.0
    private const val NEAR = 0.25
    private const val SUB = 1.0
    private const val GAP = 0.8
    private const val MERGE_PENALTY = 0.1
    private const val END_TOLERANCE = 1.0

    private fun lev(a: String, b: String): Int {
        if (a == b) return 0
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = min(min(dp[j] + 1, dp[j - 1] + 1), prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return dp[b.length]
    }

    /** Coût de substitution entre un mot du poème et un mot entendu. */
    fun subCost(p: String, h: String): Double {
        if (p == h) return MATCH
        if (TextNorm.noApostrophe(p) == TextNorm.noApostrophe(h)) return MATCH
        if (Homophones.sameGroup(p, h)) return MATCH
        // élision omise ou ajoutée : « l'haleine » entendu « haleine »
        val pr = TextNorm.elisionRest(p)
        val hr = TextNorm.elisionRest(h)
        if (pr != null && (pr == h || Homophones.sameGroup(pr, h))) return MATCH
        if (hr != null && (hr == p || Homophones.sameGroup(p, hr))) return MATCH
        if (pr != null && hr != null && pr == hr) return MATCH
        // pluriel / accord muet : même son
        val ps = p.trimEnd('s', 'x'); val hs = h.trimEnd('s', 'x')
        if (ps.length >= 3 && ps == hs) return NEAR
        // pluriels et homophones combinés (ex. « leurs » / « leur »)
        if (ps.length >= 2 && Homophones.sameGroup(ps, hs)) return NEAR
        val d = lev(p, h)
        val m = max(p.length, h.length)
        if (m >= 7 && d == 1) return NEAR
        return SUB
    }

    /** Découpe le poème en mots affichables (ponctuation conservée autour de chaque mot). */
    fun poemWords(lines: List<String>): List<PoemWord> {
        val out = mutableListOf<PoemWord>()
        for ((li, line) in lines.withIndex()) {
            var i = 0
            var pendingBefore = StringBuilder()
            while (i < line.length) {
                if (TextNorm.isWordChar(line[i]) && line[i].isLetter()) {
                    // début d'un mot
                    val start = i
                    while (i < line.length && (TextNorm.isWordChar(line[i]) || line[i].isDigit())) i++
                    var end = i
                    // ponctuation qui suit (jusqu'au prochain mot)
                    val afterStart = i
                    var j = i
                    while (j < line.length && !(TextNorm.isWordChar(line[j]) && line[j].isLetter())) j++
                    val after = if (j < line.length) line.substring(afterStart, j) else line.substring(afterStart)
                    val rawTok = line.substring(start, end)
                    // sépare les traits d'union comme splitWords, en gardant l'affichage
                    val pieces = splitDisplay(rawTok)
                    for ((pi, piece) in pieces.withIndex()) {
                        val before = if (pi == 0) pendingBefore.toString() else piece.first
                        val aft = if (pi == pieces.size - 1) after else piece.third
                        out.add(PoemWord(out.size, li, before, piece.second, aft))
                    }
                    pendingBefore = StringBuilder()
                    i = j
                } else {
                    pendingBefore.append(line[i]); i++
                }
            }
            // ponctuation seule sur la ligne : rattachée au dernier mot
            if (pendingBefore.isNotEmpty() && out.isNotEmpty() && out.last().line == li) {
                val last = out.last()
                out[out.size - 1] = PoemWord(last.index, last.line, last.before, last.core, last.after + pendingBefore)
            }
        }
        return out
    }

    /** Renvoie des triplets (séparateur avant, morceau, séparateur après) pour les mots à trait d'union. */
    private fun splitDisplay(tok: String): List<Triple<String, String, String>> {
        val parts = TextNorm.splitWords(tok)
        if (parts.size <= 1) return listOf(Triple("", tok, ""))
        val res = mutableListOf<Triple<String, String, String>>()
        var pos = 0
        for ((k, p) in parts.withIndex()) {
            val idx = tok.indexOf(p, pos)
            val sepBefore = if (k == 0) "" else tok.substring(pos, idx)
            res.add(Triple(sepBefore, p, ""))
            pos = idx + p.length
        }
        // reste éventuel
        if (pos < tok.length && res.isNotEmpty()) {
            val last = res.removeAt(res.size - 1)
            res.add(Triple(last.first, last.second + tok.substring(pos), ""))
        }
        return res
    }

    fun align(lines: List<String>, transcript: String, partial: Boolean = false, earlyStop: Boolean = true): AlignmentResult {
        val words = poemWords(lines)
        val pk = words.map { TextNorm.key(it.core) }
        val heard = TextNorm.splitWords(transcript)
        val hk = heard.map { TextNorm.key(it) }
        val n = pk.size
        val m = hk.size

        val INF = 1e9
        // dp[i][j] : coût pour aligner les i premiers mots du poème et les j premiers mots entendus
        val dp = Array(n + 1) { DoubleArray(m + 1) { INF } }
        val bt = Array(n + 1) { IntArray(m + 1) }  // 1 diag, 2 up (mot du poème manquant), 3 left (mot en trop), 4 merge 1p-2h, 5 merge 2p-1h
        dp[0][0] = 0.0
        for (i in 1..n) { dp[i][0] = i * GAP; bt[i][0] = 2 }
        // en mode partiel, les mots entendus avant le début ne coûtent rien ? non.
        for (j in 1..m) { dp[0][j] = j * GAP; bt[0][j] = 3 }
        for (i in 1..n) {
            for (j in 1..m) {
                var best = dp[i - 1][j - 1] + subCost(pk[i - 1], hk[j - 1])
                var arg = 1
                val up = dp[i - 1][j] + GAP
                if (up < best) { best = up; arg = 2 }
                val left = dp[i][j - 1] + GAP
                if (left < best) { best = left; arg = 3 }
                if (j >= 2) {
                    val joined = hk[j - 2] + hk[j - 1]
                    val c = subCost(pk[i - 1], joined)
                    if (c < SUB) {
                        val v = dp[i - 1][j - 2] + c + MERGE_PENALTY
                        if (v < best) { best = v; arg = 4 }
                    }
                }
                if (i >= 2) {
                    val joined = pk[i - 2] + pk[i - 1]
                    val c = subCost(joined, hk[j - 1])
                    if (c < SUB) {
                        val v = dp[i - 2][j - 1] + c + MERGE_PENALTY
                        if (v < best) { best = v; arg = 5 }
                    }
                }
                dp[i][j] = best
                bt[i][j] = arg
            }
        }

        // Fin : on cherche où la récitation s'arrête dans le poème (le meilleur préfixe). Si réciter
        // jusqu'au bout ne coûte presque rien de plus, on garde la fin du poème ; sinon, la suite du
        // poème n'a pas été récitée. Cela évite qu'un mot de la fin (ex. « et tout meurt ») aille
        // s'aligner sur une répétition située beaucoup plus loin dans le poème.
        var bestEnd = n
        var bestCost = dp[n][m]
        for (i in n - 1 downTo 0) {
            if (dp[i][m] < bestCost - 1e-9) { bestCost = dp[i][m]; bestEnd = i }
        }
        val endI = if (dp[n][m] <= bestCost + END_TOLERANCE) n else bestEnd

        // retour arrière
        data class Op(val kind: Int, val pi: List<Int>, val hj: List<Int>)
        val ops = mutableListOf<Op>()
        var i = endI
        var j = m
        val tailMissing = (endI until n).toList()
        while (i > 0 || j > 0) {
            when (bt[i][j]) {
                1 -> { ops.add(Op(1, listOf(i - 1), listOf(j - 1))); i--; j-- }
                2 -> { ops.add(Op(2, listOf(i - 1), emptyList())); i-- }
                3 -> { ops.add(Op(3, emptyList(), listOf(j - 1))); j-- }
                4 -> { ops.add(Op(4, listOf(i - 1), listOf(j - 2, j - 1))); i--; j -= 2 }
                5 -> { ops.add(Op(5, listOf(i - 2, i - 1), listOf(j - 1))); i -= 2; j-- }
                else -> { if (i > 0) { ops.add(Op(2, listOf(i - 1), emptyList())); i-- } else { ops.add(Op(3, emptyList(), listOf(j - 1))); j-- } }
            }
        }
        ops.reverse()

        // post-traitement : un mot manquant suivi (ou précédé) d'un mot en trop = un mot remplacé
        val merged = mutableListOf<Op>()
        var k = 0
        while (k < ops.size) {
            val a = ops[k]
            val b = if (k + 1 < ops.size) ops[k + 1] else null
            if (b != null && ((a.kind == 2 && b.kind == 3) || (a.kind == 3 && b.kind == 2))) {
                val miss = if (a.kind == 2) a else b
                val ext = if (a.kind == 3) a else b
                merged.add(Op(6, miss.pi, ext.hj)); k += 2
            } else { merged.add(a); k++ }
        }

        var correct = 0; var wrong = 0; var missing = 0; var extra = 0
        val extraEnd = mutableListOf<String>()
        var lastPoem = -1
        val pendingExtra = mutableListOf<String>()
        fun placeExtra(list: List<String>, nextPoem: Int?) {
            extra += list.size
            if (nextPoem != null) words[nextPoem].extraBefore.addAll(list) else extraEnd.addAll(list)
        }
        for (op in merged) {
            when (op.kind) {
                1, 4 -> {
                    val p = op.pi[0]
                    if (pendingExtra.isNotEmpty()) { placeExtra(pendingExtra.toList(), p); pendingExtra.clear() }
                    words[p].state = WordState.CORRECT; correct++; lastPoem = p
                }
                5 -> {
                    val p0 = op.pi[0]
                    if (pendingExtra.isNotEmpty()) { placeExtra(pendingExtra.toList(), p0); pendingExtra.clear() }
                    for (p in op.pi) { words[p].state = WordState.CORRECT; correct++; lastPoem = p }
                }
                2 -> {
                    val p = op.pi[0]
                    if (pendingExtra.isNotEmpty()) { placeExtra(pendingExtra.toList(), p); pendingExtra.clear() }
                    words[p].state = WordState.MISSING; missing++; lastPoem = p
                }
                6 -> {
                    val p = op.pi[0]
                    if (pendingExtra.isNotEmpty()) { placeExtra(pendingExtra.toList(), p); pendingExtra.clear() }
                    words[p].state = WordState.WRONG; words[p].heard.addAll(op.hj.map { heard[it] }); wrong++; lastPoem = p
                }
                3 -> { pendingExtra.addAll(op.hj.map { heard[it] }) }
            }
        }
        // substitutions directes (diagonale avec coût SUB) : déjà marquées CORRECT ci-dessus ? non, à corriger
        // -> on refait la classification des diagonales
        // (voir seconde passe ci-dessous)
        val tailExtra = pendingExtra.toList()
        pendingExtra.clear()
        var tailStart = endI
        if (tailExtra.isNotEmpty() && endI < n) {
            // mots entendus après le dernier mot aligné : s'ils précèdent des mots du poème non récités,
            // ce sont sans doute ces mots-là, mal dits (« tout meurt » au lieu de « tout dort »)
            var e = 0
            while (e < tailExtra.size && tailStart < n) {
                words[tailStart].state = WordState.WRONG
                words[tailStart].heard.add(tailExtra[e])
                wrong++
                tailStart++
                e++
            }
            if (e < tailExtra.size) placeExtra(tailExtra.subList(e, tailExtra.size), null)
        } else if (tailExtra.isNotEmpty()) {
            placeExtra(tailExtra, null)
        }

        // seconde passe : reclasser les mots du poème alignés avec un mot entendu différent
        // On reconstruit la correspondance à partir des opérations.
        for (op in merged) {
            if (op.kind == 1) {
                val p = op.pi[0]; val h = op.hj[0]
                if (subCost(pk[p], hk[h]) >= SUB) {
                    words[p].state = WordState.WRONG; words[p].heard.add(heard[h]); correct--; wrong++
                }
            } else if (op.kind == 4) {
                val p = op.pi[0]
                val joined = hk[op.hj[0]] + hk[op.hj[1]]
                if (subCost(pk[p], joined) >= SUB) {
                    words[p].state = WordState.WRONG; words[p].heard.addAll(op.hj.map { heard[it] }); correct--; wrong++
                }
            }
        }
        for (p in tailStart until n) {
            if (partial) words[p].state = WordState.PENDING
            else if (earlyStop) words[p].state = WordState.NOT_RECITED
            else { words[p].state = WordState.MISSING; missing++ }
        }
        val notRecited = words.count { it.state == WordState.NOT_RECITED }
        return AlignmentResult(words, extraEnd, correct, wrong, missing, extra, notRecited)
    }
}
