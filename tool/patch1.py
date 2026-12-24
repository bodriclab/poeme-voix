
p='app/src/main/java/fr/poeme/voix/Aligner.kt'
s=open(p).read()
s='\n'.join(l for l in s.split('\n') if 'PV_DEBUG' not in l)
old_start=s.index("        // fin : en mode partiel")
old_end=s.index("        // retour arrière")
new='''        // Fin : on cherche où la récitation s'arrête dans le poème (le meilleur préfixe). Si réciter
        // jusqu'au bout ne coûte presque rien de plus, on garde la fin du poème ; sinon, la suite du
        // poème n'a pas été récitée. Cela évite qu'un mot de la fin (ex. « et tout meurt ») aille
        // s'aligner sur une répétition située beaucoup plus loin dans le poème.
        var bestEnd = n
        var bestCost = dp[n][m]
        for (i in n - 1 downTo 0) {
            if (dp[i][m] < bestCost - 1e-9) { bestCost = dp[i][m]; bestEnd = i }
        }
        val endI = if (dp[n][m] <= bestCost + END_TOLERANCE) n else bestEnd

'''
s=s[:old_start]+new+s[old_end:]
s=s.replace("    private const val MERGE_PENALTY = 0.1\n","    private const val MERGE_PENALTY = 0.1\n    private const val END_TOLERANCE = 1.0\n")
open(p,'w').write(s)

t='app/src/test/java/fr/poeme/voix/AlignerTest.kt'
s=open(t).read()
s='\n'.join(l for l in s.split('\n') if 'nonpartiel' not in l and 'println(Aligner.poemWords' not in l and 'println(TextNorm.splitWords' not in l and 'println(djinns)' not in l)
s=s.replace('val r = Aligner.align(djinns, t, partial = true)','val r = Aligner.align(djinns, t)')
add = '''    @Test fun arretAnticipe() {
        // récitation arrêtée après la 1re strophe : la suite est « oubliée », sans aller chercher la fin du poème
        val t = "murs ville et port asile de mort mer grise où brise la brise tout dort"
        val r = Aligner.align(djinns, t)
        println(show(djinns, t).take(120))
        assertEquals(15, r.correct); assertEquals(0, r.wrong); assertEquals(0, r.extra)
        assertEquals(r.total - 15, r.missing)
    }

    @Test fun finFausse() {
        // dernier mot faux : doit rester « faux », pas « oublié » + « en trop »
        val lines = listOf("Tout dort.")
        val r = Aligner.align(lines, "tout meurt")
        println(show(lines, "tout meurt"))
        assertEquals(1, r.wrong); assertEquals(0, r.missing)
    }

    @Test fun partielEnDirect() {
        val t = "murs ville et port asile de mort"
        val r = Aligner.align(djinns, t, partial = true)
        assertEquals(WordState.PENDING, r.words.last().state)
        assertEquals(0, r.missing)
    }

    @Test fun djinnsComplet()'''
s=s.replace('    @Test fun djinnsComplet()', add, 1)
open(t,'w').write(s)
print("patched")
