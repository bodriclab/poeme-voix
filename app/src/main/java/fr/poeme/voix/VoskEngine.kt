package fr.poeme.voix

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.StorageService
import java.io.File
import kotlin.concurrent.thread

/**
 * Méthode B : Vosk, modèle français léger (vosk-model-small-fr-0.22) embarqué dans l'APK.
 * Le micro est enregistré par l'appli et transcrit entièrement sur le téléphone, sans réseau.
 *
 * Deux décodages sont faits sur le même enregistrement :
 *  - « guidé » : grammaire Vosk limitée à la suite des mots du poème (plus [unk] pour un mot hors poème).
 *    Le décodeur vérifie alors si les mots attendus ont été prononcés, au lieu de deviner les mots.
 *    Un mot faux, oublié, répété ou ajouté reste visible (tests sur la voix de synthèse et sur l'enregistrement de Cédric).
 *  - « libre » : transcription libre, affichée pour comparaison.
 */
class VoskEngine(private val context: Context) {
    interface Listener {
        fun onStatus(message: String)
        /** guided = texte guidé par le poème ; free = transcription libre. */
        fun onStopped(guided: String, free: String)
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var model: Model? = null
    @Volatile private var loading = false
    @Volatile private var running = false
    val sampleRate = 16000

    val isReady: Boolean get() = model != null

    fun prepare(onReady: () -> Unit, onError: (String) -> Unit) {
        if (model != null) { onReady(); return }
        if (loading) return
        loading = true
        thread(name = "vosk-load") {
            try {
                val path = StorageService.sync(context, "model-fr", "model")
                val m = Model(path)
                model = m
                main.post { loading = false; onReady() }
            } catch (e: Throwable) {
                main.post { loading = false; onError(e.message ?: e.toString()) }
            }
        }
    }

    /** Mots absents du vocabulaire du modèle, repérés dans le journal de Vosk (« Ignoring word missing in vocabulary »). */
    private val unknownWords = HashSet<String>(listOf("brûle-gueule", "indolents", "narguons"))

    private fun known(w: String): Boolean = w.lowercase().replace('’', '\'') !in unknownWords

    /**
     * Grammaire : la suite complète des mots du poème, plus [unk] pour laisser passer un mot hors poème.
     * Un mot à trait d'union absent du vocabulaire (« brûle-gueule ») est découpé en ses parties, que le
     * modèle connaît ; sinon il ne peut jamais être reconnu et devient une fausse erreur.
     */
    fun poemGrammar(lines: List<String>): String {
        val words = ArrayList<String>()
        for (raw in TextNorm.splitWords(lines.joinToString(" "))) {
            val w = raw.lowercase().replace('’', '\'')
            if ('-' in w && !known(w)) {
                for (part in w.split('-')) if (part.isNotEmpty()) words.add(part)
            } else words.add(w)
        }
        return JSONArray().put(words.joinToString(" ")).put("[unk]").toString()
    }

    /**
     * Grammaire « variantes » : le poème, plus une phrase pour chaque mot grammatical remplacé par un autre
     * mot grammatical. Elle permet d'entendre une petite faute d'article, de déterminant ou de pronom que
     * le mode guidé corrige de lui-même.
     */
    fun variantGrammar(lines: List<String>): String {
        val words = org.json.JSONArray(poemGrammar(lines)).getString(0).split(" ").filter { it.isNotEmpty() }
        val sents = LinkedHashSet<String>()
        sents.add(words.joinToString(" "))
        for ((i, w) in words.withIndex()) {
            if (!FuncCheck.isFunc(w)) continue
            for (f in FuncCheck.VARIANTS) if (f != w) sents.add((words.subList(0, i) + f + words.subList(i + 1, words.size)).joinToString(" "))
        }
        val arr = org.json.JSONArray()
        for (x in sents) arr.put(x)
        arr.put("[unk]")
        return arr.toString()
    }

    /** Construit la grammaire une première fois pour relever les mots hors vocabulaire, puis la reconstruit. */
    private fun grammarFor(m: Model, lines: List<String>): String {
        var g = poemGrammar(lines)
        repeat(2) {
            val baos = java.io.ByteArrayOutputStream()
            val old = System.err
            try {
                System.setErr(java.io.PrintStream(baos, true, "UTF-8"))
                Recognizer(m, sampleRate.toFloat(), g).close()
            } catch (_: Throwable) {
            } finally {
                System.setErr(old)
            }
            val found = Regex("missing in vocabulary: '([^']+)'").findAll(baos.toString("UTF-8")).map { it.groupValues[1] }.toList()
            if (found.isEmpty()) return g
            unknownWords.addAll(found)
            g = poemGrammar(lines)
        }
        return g
    }

    @SuppressLint("MissingPermission")
    fun start(poemLines: List<String>, listener: Listener) {
        val m = model ?: run { listener.onStatus("Modèle Vosk pas encore chargé."); return }
        running = true
        thread(name = "vosk-rec") {
            val pcm = ArrayList<ShortArray>()
            var audio: AudioRecord? = null
            try {
                val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val bufSize = maxOf(minBuf, sampleRate)
                audio = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize * 2)
                if (audio.state != AudioRecord.STATE_INITIALIZED) {
                    audio.release()
                    audio = AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize * 2)
                }
                audio.startRecording()
                main.post { listener.onStatus("J'écoute… (Vosk, hors ligne)") }
                while (running) {
                    val buf = ShortArray(sampleRate / 5)
                    val n = audio.read(buf, 0, buf.size)
                    if (n > 0) pcm.add(if (n == buf.size) buf else buf.copyOf(n))
                }
                try { audio.stop() } catch (_: Exception) {}
            } catch (e: Throwable) {
                main.post { listener.onStatus("Erreur micro : ${e.message}") }
            } finally {
                try { audio?.release() } catch (_: Exception) {}
            }
            main.post { listener.onStatus("Analyse de l'enregistrement…") }
            var guided = ""
            var free = ""
            try {
                // copie pour réécoute éventuelle
                savePcm(pcm)
                val g = decode(m, pcm, grammarFor(m, poemLines), alternatives = true)
                val fr = decode(m, pcm, null)
                free = fr.text
                var toks = GuidedRepair.repair(g.segments)
                toks = FreeCheck.apply(toks, fr.freeWords)
                toks = GuidedRepair.dropUnsupportedInsertions(poemLines, toks)
                try {
                    val vr = decode(m, pcm, variantGrammar(poemLines))
                    toks = FuncCheck.apply(toks, vr.freeWords, fr.freeWords)
                } catch (_: Throwable) {
                    // le décodage variantes est un contrôle en plus : s'il échoue, on garde le résultat précédent
                }
                guided = GuidedRepair.text(toks)
                if (guided.isEmpty()) guided = g.text
            } catch (e: Throwable) {
                main.post { listener.onStatus("Erreur Vosk : ${e.message}") }
            }
            val g = guided
            val f = free
            main.post { listener.onStopped(g, f) }
        }
    }

    private class Decoded(val text: String, val segments: List<List<GuidedRepair.Alt>>, val freeWords: List<FreeCheck.FreeWord>)

    private fun words(text: String): List<String> = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    private fun parse(json: String, alts: Boolean): Pair<String, List<GuidedRepair.Alt>> {
        val o = JSONObject(json)
        if (alts && o.has("alternatives")) {
            val arr = o.getJSONArray("alternatives")
            val list = ArrayList<GuidedRepair.Alt>()
            for (k in 0 until arr.length()) {
                val a = arr.getJSONObject(k)
                val ws = words(a.optString("text"))
                var starts: DoubleArray? = null
                var ends: DoubleArray? = null
                val res = a.optJSONArray("result")
                if (res != null && res.length() == ws.size) {
                    starts = DoubleArray(ws.size) { res.getJSONObject(it).optDouble("start", -1.0) }
                    ends = DoubleArray(ws.size) { res.getJSONObject(it).optDouble("end", -1.0) }
                }
                list.add(GuidedRepair.Alt(a.optDouble("confidence", 0.0), ws, starts, ends))
            }
            return Pair(list.firstOrNull()?.words?.joinToString(" ") ?: "", list)
        }
        val t = o.optString("text").trim()
        return Pair(t, listOf(GuidedRepair.Alt(0.0, words(t))))
    }

    private fun freeWordsOf(json: String): List<FreeCheck.FreeWord> {
        val res = JSONObject(json).optJSONArray("result") ?: return emptyList()
        val out = ArrayList<FreeCheck.FreeWord>()
        for (k in 0 until res.length()) {
            val w = res.getJSONObject(k)
            out.add(FreeCheck.FreeWord(w.optString("word"), w.optDouble("conf", 0.0), w.optDouble("start", 0.0), w.optDouble("end", 0.0)))
        }
        return out
    }

    private fun decode(m: Model, pcm: List<ShortArray>, grammar: String?, alternatives: Boolean = false): Decoded {
        val rec = if (grammar != null) Recognizer(m, sampleRate.toFloat(), grammar) else Recognizer(m, sampleRate.toFloat())
        val parts = mutableListOf<String>()
        val segs = ArrayList<List<GuidedRepair.Alt>>()
        val fw = ArrayList<FreeCheck.FreeWord>()
        try {
            if (alternatives) rec.setMaxAlternatives(GuidedRepair.MAX_ALTERNATIVES)
            rec.setWords(true)
            for (buf in pcm) {
                if (rec.acceptWaveForm(buf, buf.size)) {
                    val js = rec.result
                    val (t, a) = parse(js, alternatives)
                    if (t.isNotEmpty()) { parts.add(t); segs.add(a) }
                    fw.addAll(freeWordsOf(js))
                }
            }
            val js = rec.finalResult
            val (t, a) = parse(js, alternatives)
            if (t.isNotEmpty()) { parts.add(t); segs.add(a) }
            fw.addAll(freeWordsOf(js))
        } finally {
            rec.close()
        }
        return Decoded(parts.joinToString(" ").replace("[unk]", "motinconnu").trim(), segs, fw)
    }

    private fun savePcm(pcm: List<ShortArray>) {
        try {
            java.io.DataOutputStream(File(context.filesDir, "dernier_vosk.pcm").outputStream().buffered()).use { out ->
                for (buf in pcm) for (v in buf) {
                    out.writeByte(v.toInt() and 0xff)
                    out.writeByte((v.toInt() shr 8) and 0xff)
                }
            }
        } catch (_: Exception) {}
    }

    fun stop() {
        running = false
    }
}
