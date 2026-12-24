package fr.poeme.voix

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.StorageService
import java.io.File
import kotlin.concurrent.thread

/**
 * Méthode B : Vosk, modèle français léger (vosk-model-small-fr-0.22) embarqué dans l'APK.
 * Le micro est enregistré par l'appli et transcrit entièrement sur le téléphone, sans réseau.
 */
class VoskEngine(private val context: Context) {
    interface Listener {
        fun onTranscript(text: String, partial: String)
        fun onStatus(message: String)
        fun onStopped(text: String)
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var model: Model? = null
    @Volatile private var loading = false
    @Volatile private var running = false
    private var worker: Thread? = null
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

    @SuppressLint("MissingPermission")
    fun start(listener: Listener) {
        val m = model ?: run { listener.onStatus("Modèle Vosk pas encore chargé."); return }
        running = true
        worker = thread(name = "vosk-rec") {
            val finals = mutableListOf<String>()
            var rec: Recognizer? = null
            var audio: AudioRecord? = null
            var pcm: java.io.DataOutputStream? = null
            try {
                rec = Recognizer(m, sampleRate.toFloat())
                val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val bufSize = maxOf(minBuf, sampleRate) // au moins 0,5 s
                audio = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize * 2)
                if (audio.state != AudioRecord.STATE_INITIALIZED) {
                    audio.release()
                    audio = AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize * 2)
                }
                // garde une copie du son pour pouvoir le réécouter / réanalyser plus tard
                val wav = File(context.filesDir, "dernier_vosk.pcm")
                pcm = java.io.DataOutputStream(wav.outputStream().buffered())
                audio.startRecording()
                main.post { listener.onStatus("J'écoute… (Vosk, hors ligne)") }
                val buf = ShortArray(sampleRate / 10 * 2) // 0,2 s
                val bytes = ByteArray(buf.size * 2)
                while (running) {
                    val n = audio.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    for (i in 0 until n) {
                        val v = buf[i].toInt()
                        bytes[2 * i] = (v and 0xff).toByte()
                        bytes[2 * i + 1] = ((v shr 8) and 0xff).toByte()
                    }
                    pcm.write(bytes, 0, n * 2)
                    if (rec.acceptWaveForm(buf, n)) {
                        val t = JSONObject(rec.result).optString("text").trim()
                        if (t.isNotEmpty()) finals.add(t)
                        val full = finals.joinToString(" ")
                        main.post { listener.onTranscript(full, "") }
                    } else {
                        val p = JSONObject(rec.partialResult).optString("partial").trim()
                        val full = finals.joinToString(" ")
                        main.post { listener.onTranscript(full, p) }
                    }
                }
                try { audio.stop() } catch (_: Exception) {}
                val last = JSONObject(rec.finalResult).optString("text").trim()
                if (last.isNotEmpty()) finals.add(last)
            } catch (e: Throwable) {
                main.post { listener.onStatus("Erreur Vosk : ${e.message}") }
            } finally {
                try { pcm?.close() } catch (_: Exception) {}
                try { audio?.release() } catch (_: Exception) {}
                try { rec?.close() } catch (_: Exception) {}
                val full = finals.joinToString(" ").trim()
                main.post { listener.onStopped(full) }
            }
        }
    }

    fun stop() {
        running = false
    }
}
