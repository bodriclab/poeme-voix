package fr.poeme.voix

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Méthode A : reconnaissance vocale d'Android en français, en demandant la reconnaissance
 * sur l'appareil. Le service s'arrête souvent après un silence : on le relance jusqu'à ce que
 * l'utilisateur appuie sur Arrêter, et on concatène les segments.
 */
class AndroidRecognizer(
    private val context: Context,
    private val listener: Listener,
) {
    interface Listener {
        fun onTranscript(text: String, partial: String)
        fun onStatus(message: String)
        fun onStopped(text: String)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private val segments = mutableListOf<String>()
    private var partial = ""
    private var running = false
    private var stopping = false
    private var usedOnDevice = false
    private var fallbackTried = false
    private var restarts = 0
    private var biasing: List<String>? = null
    private var sessionStart = 0L
    private var gotAnythingThisSession = false

    val onDeviceAvailable: Boolean
        get() = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    val recognitionAvailable: Boolean
        get() = SpeechRecognizer.isRecognitionAvailable(context) || onDeviceAvailable

    fun start(biasWords: List<String>?) {
        segments.clear()
        partial = ""
        restarts = 0
        fallbackTried = false
        biasing = biasWords
        running = true
        stopping = false
        usedOnDevice = onDeviceAvailable
        createRecognizer()
        listen()
    }

    private fun createRecognizer() {
        recognizer?.destroy()
        recognizer = if (usedOnDevice && Build.VERSION.SDK_INT >= 31) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
        recognizer?.setRecognitionListener(rl)
    }

    private fun intent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "fr-FR")
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        // laisse un peu plus de temps avant de couper sur un silence (indicatif, souvent ignoré)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
        val b = biasing
        if (b != null && Build.VERSION.SDK_INT >= 33) {
            putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(b))
        }
    }

    private fun listen() {
        if (!running) return
        partial = ""
        gotAnythingThisSession = false
        sessionStart = System.currentTimeMillis()
        try {
            recognizer?.startListening(intent())
        } catch (e: Exception) {
            listener.onStatus("Erreur : ${e.message}")
        }
    }

    /** Arrêt demandé par l'utilisateur : on attend le dernier résultat. */
    fun stop() {
        if (!running) return
        stopping = true
        try { recognizer?.stopListening() } catch (_: Exception) {}
        handler.postDelayed({ if (stopping) finish() }, 2500)
    }

    fun cancel() {
        running = false
        stopping = false
        handler.removeCallbacksAndMessages(null)
        try { recognizer?.cancel() } catch (_: Exception) {}
        recognizer?.destroy()
        recognizer = null
    }

    private fun finish() {
        if (!running) return
        running = false
        stopping = false
        handler.removeCallbacksAndMessages(null)
        if (partial.isNotBlank()) { segments.add(partial.trim()); partial = "" }
        try { recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
        listener.onStopped(fullText())
    }

    private fun fullText(): String = segments.joinToString(" ").trim()

    private fun restart(delayMs: Long) {
        if (!running || stopping) return
        restarts++
        handler.postDelayed({ if (running && !stopping) listen() }, delayMs)
    }

    private fun best(results: Bundle?): String {
        val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return ""
        return list.firstOrNull()?.trim() ?: ""
    }

    private val rl = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            val mode = if (usedOnDevice) "reconnaissance sur l'appareil" else "service de reconnaissance Android"
            listener.onStatus("J'écoute… ($mode" + (if (restarts > 0) ", reprise n°$restarts" else "") + ")")
        }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}

        override fun onError(error: Int) {
            if (!running) return
            if (stopping) {
                if (partial.isNotBlank()) { segments.add(partial.trim()); partial = "" }
                finish(); return
            }
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    if (partial.isNotBlank()) { segments.add(partial.trim()); partial = "" }
                    // évite une boucle trop rapide si le service répond immédiatement
                    val quick = System.currentTimeMillis() - sessionStart < 700
                    restart(if (quick) 600 else 150)
                }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                    try { recognizer?.cancel() } catch (_: Exception) {}
                    restart(500)
                }
                SpeechRecognizer.ERROR_CLIENT -> restart(400)
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                12 /* ERROR_LANGUAGE_UNAVAILABLE API 31 */, 13 /* ERROR_CANNOT_CHECK_SUPPORT */ -> {
                    if (usedOnDevice && !fallbackTried) {
                        fallbackTried = true
                        usedOnDevice = false
                        listener.onStatus("Français indisponible sur l'appareil : passage au service de reconnaissance Android.")
                        createRecognizer()
                        restart(200)
                    } else {
                        listener.onStatus("Le français n'est pas disponible pour la reconnaissance Android.")
                        finish()
                    }
                }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    listener.onStatus("Permission micro refusée.")
                    finish()
                }
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> {
                    if (usedOnDevice && !fallbackTried) {
                        fallbackTried = true
                        usedOnDevice = false
                        createRecognizer()
                        restart(200)
                    } else {
                        listener.onStatus("Erreur réseau du service de reconnaissance : il essaie peut-être de passer par Internet.")
                        restart(800)
                    }
                }
                else -> {
                    listener.onStatus("Erreur de reconnaissance (code $error).")
                    restart(600)
                }
            }
        }

        override fun onResults(results: Bundle?) {
            if (!running) return
            val t = best(results)
            if (t.isNotBlank()) segments.add(t) else if (partial.isNotBlank()) segments.add(partial.trim())
            partial = ""
            listener.onTranscript(fullText(), "")
            if (stopping) finish() else restart(120)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!running) return
            val t = best(partialResults)
            if (t.isNotBlank()) {
                partial = t
                listener.onTranscript(fullText(), partial)
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }
}
