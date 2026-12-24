package fr.poeme.voix

/**
 * Mots du poème absents du vocabulaire du modèle Vosk (« indolents », « narguons ») : le mode guidé ne peut
 * jamais les reconnaître, il met d'autres mots à la place (« un de » pour « indolents »). On ne peut donc
 * pas savoir si l'utilisateur les a bien dits : ils sont affichés comme « non vérifiables », sans être
 * comptés comme faute, et les mots entendus à leur place ne sont pas comptés « en trop ».
 */
object VocabCheck {
    val OUT_OF_VOCAB = setOf("indolents", "narguons", "brûle-gueule")

    fun apply(res: AlignmentResult): AlignmentResult {
        var correct = res.correct
        var wrong = res.wrong
        var missing = res.missing
        var extra = res.extra
        for (w in res.words) {
            val k = TextNorm.key(w.core).replace("-", "")
            if (k !in OUT_OF_VOCAB) continue
            if (w.state == WordState.NOT_RECITED || w.state == WordState.PENDING) continue
            when (w.state) {
                WordState.WRONG -> { wrong--; correct++ }
                WordState.MISSING -> { missing--; correct++ }
                else -> {}
            }
            if (w.extraBefore.isNotEmpty()) { extra -= w.extraBefore.size; w.extraBefore.clear() }
            w.heard.clear()
            w.state = WordState.UNCHECKED
        }
        return AlignmentResult(res.words, res.extraEnd, correct, wrong, missing, extra, res.notRecited)
    }
}
