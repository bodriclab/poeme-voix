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

    /** Grammaire : la suite complète des mots du poème, plus [unk] pour laisser passer un mot hors poème. */
    fun poemGrammar(lines: List<String>): String {
        val words = TextNorm.splitWords(lines.joinToString(" ")).map { it.lowercase().replace('’', '\'') }
        val phrase = words.joinToString(" ")
        return JSONArray().put(phrase).put("[unk]").toString()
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
                guided = decode(m, pcm, poemGrammar(poemLines))
                free = decode(m, pcm, null)
            } catch (e: Throwable) {
                main.post { listener.onStatus("Erreur Vosk : ${e.message}") }
            }
            val g = guided
            val f = free
            main.post { listener.onStopped(g, f) }
        }
    }

    private fun decode(m: Model, pcm: List<ShortArray>, grammar: String?): String {
        val rec = if (grammar != null) Recognizer(m, sampleRate.toFloat(), grammar) else Recognizer(m, sampleRate.toFloat())
        val parts = mutableListOf<String>()
        try {
            for (buf in pcm) {
                if (rec.acceptWaveForm(buf, buf.size)) {
                    val t = JSONObject(rec.result).optString("text").trim()
                    if (t.isNotEmpty()) parts.add(t)
                }
            }
            val last = JSONObject(rec.finalResult).optString("text").trim()
            if (last.isNotEmpty()) parts.add(last)
        } finally {
            rec.close()
        }
        return parts.joinToString(" ").replace("[unk]", "motinconnu").trim()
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
