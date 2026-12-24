
p='app/src/test/java/fr/poeme/voix/AlignerTest.kt'
s=open(p).read()
s=s.replace('''    @Test fun djinnsComplet()''','''    /** Écrit un exemple de résultat pour la capture d'écran (simulation, pas une vraie récitation). */
    @Test fun exemplePourCapture() {
        val t = "mur ville et port asile de mort mer grise où souffle la brise et tout dort " +
            "dans la plaine naît un bruit c'est l'haleine de la nuit elle brame comme une âme qu'une flamme toujours suit " +
            "la voix plus haute semble un grelot d'un nain qui saute c'est le galop il fuit s'élance puis en cadence sur un pied danse au bout d'un flot " +
            "la rumeur approche l'écho la redit c'est comme la cloche d'un couvent maudit comme un bruit de foule qui tonne et qui roule et tantôt s'écroule et tantôt grandit " +
            "dieu la voix sépulcrale des djinns quel bruit ils font fuyons sous la spirale de l'escalier profond déjà s'éteint ma lampe"
        val r = Aligner.align(djinns, t)
        val sb = StringBuilder()
        sb.append("{\\n  \\"transcript\\": \\"" + t + "\\",\\n  \\"words\\": [\\n")
        val items = mutableListOf<String>()
        for (w in r.words) {
            val st = when (w.state) { WordState.WRONG -> "wrong"; WordState.MISSING -> "missing"; WordState.PENDING -> "pending"; else -> "correct" }
            fun q(x: String) = "\\"" + x.replace("\\\\", "\\\\\\\\").replace("\\"", "\\\\\\"") + "\\""
            items.add("    {\\"line\\": " + w.line + ", \\"before\\": " + q(w.before) + ", \\"core\\": " + q(w.core) +
                ", \\"after\\": " + q(w.after) + ", \\"state\\": \\"" + st + "\\", \\"extra\\": [" + w.extraBefore.joinToString(", ") { q(it) } + "]}")
        }
        sb.append(items.joinToString(",\\n"))
        sb.append("\\n  ],\\n  \\"extraEnd\\": [" + r.extraEnd.joinToString(", ") { "\\"" + it + "\\"" } + "],\\n")
        sb.append("  \\"correct\\": " + r.correct + ", \\"wrong\\": " + r.wrong + ", \\"missing\\": " + r.missing + ", \\"extra\\": " + r.extra + ", \\"total\\": " + r.total + "\\n}\\n")
        java.io.File("/workspace/poeme-voix/src/exemple_resultat.json").writeText(sb.toString())
        println(show(djinns, t).take(700))
    }

    @Test fun djinnsComplet()''',1)
open(p,'w').write(s)
print('ok')
