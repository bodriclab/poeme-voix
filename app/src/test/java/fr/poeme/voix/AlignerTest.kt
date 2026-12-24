package fr.poeme.voix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AlignerTest {
    private val djinns: List<String> by lazy {
        val f = File("src/main/assets/poems.json")
        val arr = org.json.JSONArray(f.readText())
        val ls = arr.getJSONObject(0).getJSONArray("lines")
        (0 until ls.length()).map { ls.getString(it) }
    }

    private fun states(lines: List<String>, t: String): List<Pair<String, WordState>> =
        Aligner.align(lines, t).words.map { it.core to it.state }

    private fun show(lines: List<String>, t: String): String {
        val r = Aligner.align(lines, t)
        val sb = StringBuilder()
        for (w in r.words) {
            if (w.extraBefore.isNotEmpty()) sb.append("[" + w.extraBefore.joinToString(" ") + "] ")
            sb.append(when (w.state) { WordState.WRONG -> "<" + w.core + ">"; WordState.MISSING -> "_" + w.core + "_"; else -> w.core })
            sb.append(" ")
        }
        if (r.extraEnd.isNotEmpty()) sb.append("[" + r.extraEnd.joinToString(" ") + "]")
        return sb.toString().trim() + "  | justes=${r.correct} faux=${r.wrong} oubliés=${r.missing} en trop=${r.extra}"
    }

    @Test fun parfait() {
        val lines = listOf("Murs, ville,", "Et port.")
        val r = Aligner.align(lines, "murs ville et port")
        println(show(lines, "murs ville et port"))
        assertEquals(4, r.correct); assertEquals(0, r.wrong); assertEquals(0, r.missing); assertEquals(0, r.extra)
    }

    @Test fun motOublie() {
        val lines = listOf("Dans la plaine", "Naît un bruit.")
        val t = "dans la plaine naît bruit"
        println(show(lines, t))
        val s = states(lines, t).toMap()
        assertEquals(WordState.MISSING, s["un"])
        val r = Aligner.align(lines, t)
        assertEquals(1, r.missing); assertEquals(0, r.wrong); assertEquals(0, r.extra)
    }

    @Test fun motRemplace() {
        val lines = listOf("Mer grise", "Où brise", "La brise,")
        val t = "mer grise où souffle la brise"
        println(show(lines, t))
        val r = Aligner.align(lines, t)
        val w = r.words.first { it.core == "brise" }
        assertEquals(WordState.WRONG, w.state)
        assertEquals(listOf("souffle"), w.heard)
        assertEquals(1, r.wrong); assertEquals(0, r.missing); assertEquals(0, r.extra)
    }

    @Test fun motEnTrop() {
        val lines = listOf("Tout dort.")
        val t = "tout le dort"
        println(show(lines, t))
        val r = Aligner.align(lines, t)
        assertEquals(1, r.extra); assertEquals(2, r.correct); assertEquals(0, r.wrong)
        assertEquals(listOf("le"), r.words.first { it.core == "dort" }.extraBefore)
    }

    @Test fun homophones() {
        val lines = listOf("Et port.", "Mer grise", "Où brise")
        val t = "est porc mer grise ou brise"
        println(show(lines, t))
        val r = Aligner.align(lines, t)
        assertEquals(0, r.wrong); assertEquals(0, r.missing); assertEquals(0, r.extra)
    }

    @Test fun elisions() {
        val lines = listOf("C’est l’haleine", "De la nuit.")
        val t = "c'est haleine de la nuit"
        println(show(lines, t))
        val r = Aligner.align(lines, t)
        assertEquals(0, r.wrong + r.missing + r.extra)
    }

    @Test fun arretAnticipe() {
        // récitation arrêtée après la 1re strophe : la suite est « oubliée », sans aller chercher la fin du poème
        val t = "murs ville et port asile de mort mer grise où brise la brise tout dort"
        val r = Aligner.align(djinns, t)
        println(show(djinns, t).take(120))
        assertEquals(15, r.correct); assertEquals(0, r.wrong); assertEquals(0, r.extra)
        assertEquals(0, r.missing); assertEquals(r.total - 15, r.notRecited); assertEquals(15, r.evaluated)
        val r2 = Aligner.align(djinns, t, earlyStop = false)
        assertEquals(r.total - 15, r2.missing)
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

    /** Écrit un exemple de résultat pour la capture d'écran (simulation, pas une vraie récitation). */
    @Test fun exemplePourCapture() {
        val t = "Murs, ville, Et port. Asile De mort, Mer grise où souffle La brise, Tout dort et Dans la plaine Naît un bruit. C’est l’haleine De la nuit. Elle brame Comme âme Qu’une flamme Toujours suit ! La voix plus haute Semble un grelot. D’un nain qui saute C’est le galop. Il fuit, s’élance, Puis en cadence Sur un pied danse Au bout d’un flot. La rumeur approche. L’écho la redit. C’est comme la cloche D’un couvent maudit ; Comme un bruit de foule, Qui tonne et qui roule, Et tantôt s’écroule, Et tantôt grandit. Dieu ! la voix sépulcrale Des Djinns !… Quel bruit ils font ! Fuyons sous la spirale De l’escalier profond. Déjà s’éteint ma lampe, Et l’ombre de la rampe, Qui le long du mur rampe, Monte jusqu’au plafond. C’est l’essaim des Djinns qui passe. Et tourbillonne en sifflant ! Les ifs, que leur vol fracasse, Craquent comme un pin brûlant. Leur troupeau, lourd et rapide, Volant dans l’espace vide, Semble un nuage livide Qui porte un éclair au flanc. Ils sont tout près ! — Tenons fermée Cette salle, où nous les narguons. Quel bruit dehors ! Hideuse armée De vampires et de dragons ! La poutre du toit descellée Ploie ainsi qu’une herbe mouillée, Et la vieille porte rouillée Tremble, à déraciner ses gonds ! Cris de l’enfer ! voix qui hurle et qui pleure ! L’horrible essaim, poussé par l’aquilon, Sans doute, ô ciel ! s’abat sur ma demeure. Le mur fléchit sous le noir bataillon. La maison crie et chancelle penchée, Et l’on dirait que, du sol arrachée, Ainsi qu’il chasse une feuille séchée, Le vent la roule avec leur tourbillon ! Prophète ! si ta main me sauve De ces impurs démons des soirs, J’irai prosterner mon front chauve Devant tes sacrés encensoirs ! Fais que sur ces portes fidèles Meure leur souffle d’étincelles, Et qu’en vain l’ongle de leurs ailes Grince et crie à ces vitraux noirs ! Ils sont passés ! — Leur cohorte S’envole, et fuit, et leurs pieds Cessent de battre ma porte De leurs coups multipliés. L’air est plein d’un bruit de chaînes, Et dans les forêts prochaines Frissonnent tous les grands chênes, Sous leur vol de feu pliés ! De leurs ailes lointaines Le battement décroît, Si confus dans les plaines, Si faible, que l’on croit Ouïr la sauterelle Crier d’une voix grêle, Ou pétiller la grêle Sur le plomb d’un vieux toit. D’étranges syllabes Nous viennent encor ; Ainsi, des arabes Quand sonne le cor, Un chant sur la grève Par instants s’élève, Et l’enfant qui rêve Fait des rêves d’or. Les Djinns funèbres, Fils du trépas, Dans les ténèbres Pressent leurs pas ; Leur essaim gronde : Ainsi, profonde, Murmure une onde Qu’on ne voit pas. Ce bruit vague Qui s’endort, C’est la vague Sur le bord ; C’est la plainte, Presque éteinte, D’une sainte Pour un mort. On doute La nuit… J’écoute : — Tout fuit, Tout passe ; L’espace Efface Le bruit."
            "dans la plaine naît un bruit c'est l'haleine de la nuit elle brame comme une âme qu'une flamme toujours suit " +
            "la voix plus haute semble un grelot d'un nain qui saute c'est le galop il fuit s'élance puis en cadence sur un pied danse au bout d'un flot " +
            "la rumeur approche l'écho la redit c'est comme la cloche d'un couvent maudit comme un bruit de foule qui tonne et qui roule et tantôt s'écroule et tantôt grandit " +
            "dieu la voix sépulcrale des djinns quel bruit ils font fuyons sous la spirale de l'escalier profond déjà s'éteint ma lampe"
        val r = Aligner.align(djinns, t)
        val sb = StringBuilder()
        sb.append("{\n  \"transcript\": \"" + t + "\",\n  \"words\": [\n")
        val items = mutableListOf<String>()
        for (w in r.words) {
            val st = when (w.state) { WordState.WRONG -> "wrong"; WordState.MISSING -> "missing"; WordState.PENDING -> "pending"; else -> "correct" }
            fun q(x: String) = "\"" + x.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            items.add("    {\"line\": " + w.line + ", \"before\": " + q(w.before) + ", \"core\": " + q(w.core) +
                ", \"after\": " + q(w.after) + ", \"state\": \"" + st + "\", \"extra\": [" + w.extraBefore.joinToString(", ") { q(it) } + "]}")
        }
        sb.append(items.joinToString(",\n"))
        sb.append("\n  ],\n  \"extraEnd\": [" + r.extraEnd.joinToString(", ") { "\"" + it + "\"" } + "],\n")
        sb.append("  \"correct\": " + r.correct + ", \"wrong\": " + r.wrong + ", \"missing\": " + r.missing + ", \"extra\": " + r.extra + ", \"total\": " + r.total + "\n}\n")
        java.io.File("/workspace/poeme-voix/src/exemple_resultat.json").writeText(sb.toString())
        println(show(djinns, t).take(700))
    }

    @Test fun djinnsComplet() {
        val text = djinns.joinToString(" ")
        val r = Aligner.align(djinns, text)
        println("Djinns : ${r.total} mots, justes=${r.correct}")
        assertEquals(r.total, r.correct)
        assertTrue(r.total > 400)
    }

    @Test fun djinnsAvecErreurs() {
        // strophe 1 : « Mer grise » -> « Mer grise » ok ; on oublie « Asile », on remplace « dort » par « meurt », on ajoute « et »
        val t = "murs ville et port de mort mer grise où brise la brise et tout meurt"
        val r = Aligner.align(djinns, t)
        println(show(djinns, t))
        println(djinns.take(16))
        val w = r.words
        assertEquals(WordState.MISSING, w.first { it.core == "Asile" }.state)
        assertEquals(WordState.WRONG, w.first { it.core == "dort" }.state)
        assertEquals(1, r.extra)
        // la suite du poème n'est pas encore récitée : elle reste en attente
        assertEquals(WordState.NOT_RECITED, w.last().state)
    }
}
