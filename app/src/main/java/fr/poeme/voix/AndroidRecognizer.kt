package fr.poeme.voix

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Méthode A : reconnaissance vocale d'Android en français.
 *
 * Modes essayés dans l'ordre, en passant au suivant si le précédent échoue tout de suite sans aucun mot :
 *  1. service de reconnaissance normal, sans forcer le hors-ligne (peut passer par Internet) ;
 *  2. reconnaissance sur l'appareil (Android 12+), si disponible ;
 *  3. service normal avec EXTRA_PREFER_OFFLINE.
 * Le service s'arrête souvent après un silence : on le relance jusqu'à « Arrêter », et on concatène les segments.
 * Toutes les erreurs sont notées avec l'heure, pour être affichées à la fin.
 */
class AndroidRecognizer(
    private val context: Context,
    private val listener: Listener,
) {
    interface Listener {
        fun onTranscript(text: String, partial: String)
        fun onStatus(message: String)
        /** failure non nul si aucun mot n'a été reconnu et que des erreurs se sont produites. */
        fun onStopped(text: String, failure: String?, log: String)
    }

    private enum class Mode { NORMAL, ON_DEVICE, OFFLINE }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private val segments = mutableListOf<String>()
    private var partial = ""
    private var running = false
    private var stopping = false
    private var biasing: List<String>? = null
    private var restarts = 0
    private var startedAt = 0L
    private var sessionStart = 0L
    private var modeIndex = 0
    private var modes = listOf(Mode.NORMAL)
    private val errors = mutableListOf<String>()
    private val errorCounts = linkedMapOf<String, Int>()
    private var consecutiveQuickErrors = 0
    private var heardSpeech = false

    val onDeviceAvailable: Boolean
        get() = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    val recognitionAvailable: Boolean
        get() = SpeechRecognizer.isRecognitionAvailable(context) || onDeviceAvailable

    /** Nom du service de reconnaissance utilisé par défaut. */
    fun serviceName(): String {
        return try {
            val pm = context.packageManager
            val list = pm.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            if (list.isEmpty()) "aucun service de reconnaissance trouvé"
            else list.joinToString(", ") { it.serviceInfo.packageName }
        } catch (e: Exception) { "?" }
    }

    private fun modeLabel(m: Mode) = when (m) {
        Mode.NORMAL -> "service Android normal (peut utiliser Internet)"
        Mode.ON_DEVICE -> "reconnaissance sur l'appareil"
        Mode.OFFLINE -> "service Android, hors-ligne demandé"
    }

    fun start(biasWords: List<String>?) {
        segments.clear()
        partial = ""
        errors.clear()
        errorCounts.clear()
        restarts = 0
        consecutiveQuickErrors = 0
        heardSpeech = false
        biasing = biasWords
        running = true
        stopping = false
        startedAt = System.currentTimeMillis()
        modes = mutableListOf(Mode.NORMAL).also {
            if (onDeviceAvailable) it.add(Mode.ON_DEVICE)
            it.add(Mode.OFFLINE)
        }
        modeIndex = 0
        createRecognizer()
        listen()
    }

    private fun createRecognizer() {
        try { recognizer?.destroy() } catch (_: Exception) {}
        val mode = modes[modeIndex]
        recognizer = if (mode == Mode.ON_DEVICE && Build.VERSION.SDK_INT >= 31) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
        recognizer?.setRecognitionListener(rl)
        note("mode : " + modeLabel(mode))
    }

    private fun intent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "fr-FR")
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        if (modes[modeIndex] == Mode.OFFLINE) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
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
        sessionStart = System.currentTimeMillis()
        try {
            recognizer?.startListening(intent())
        } catch (e: Exception) {
            note("exception au démarrage : ${e.message}")
            listener.onStatus("Erreur : ${e.message}")
        }
    }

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
        try { recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
    }

    private fun elapsed(): String = String.format(java.util.Locale.FRANCE, "%.1f s", (System.currentTimeMillis() - startedAt) / 1000.0)

    private fun note(msg: String) {
        errors.add(elapsed() + " · " + msg)
    }

    private fun finish() {
        if (!running) return
        running = false
        stopping = false
        handler.removeCallbacksAndMessages(null)
        if (partial.isNotBlank()) { segments.add(partial.trim()); partial = "" }
        try { recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
        val text = fullText()
        var failure: String? = null
        if (text.isEmpty()) {
            val summary = if (errorCounts.isEmpty()) "aucune erreur signalée par Android"
            else errorCounts.entries.joinToString(", ") { "${it.key} ×${it.value}" }
            failure = "La reconnaissance Android n'a renvoyé aucun mot. " + summary + "."
        }
        val log = "Services : " + serviceName() + "\n" + errors.takeLast(25).joinToString("\n")
        listener.onStopped(text, failure, log)
    }

    private fun fullText(): String = segments.joinToString(" ").trim()

    private fun restart(delayMs: Long) {
        if (!running || stopping) return
        restarts++
        handler.postDelayed({ if (running && !stopping) listen() }, delayMs)
    }

    /** Passe au mode suivant si rien n'a encore été reconnu. Renvoie faux s'il n'y a plus de mode. */
    private fun nextMode(): Boolean {
        if (segments.isNotEmpty() || partial.isNotBlank()) return false
        if (modeIndex + 1 >= modes.size) return false
        modeIndex++
        listener.onStatus("Échec, essai : " + modeLabel(modes[modeIndex]))
        createRecognizer()
        restart(300)
        return true
    }

    private fun errorName(e: Int) = when (e) {
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "délai réseau dépassé (1)"
        SpeechRecognizer.ERROR_NETWORK -> "erreur réseau (2)"
        SpeechRecognizer.ERROR_AUDIO -> "erreur audio (3)"
        SpeechRecognizer.ERROR_SERVER -> "erreur du serveur (4)"
        SpeechRecognizer.ERROR_CLIENT -> "erreur client (5)"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "aucune parole entendue (6)"
        SpeechRecognizer.ERROR_NO_MATCH -> "aucun mot reconnu (7)"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "reconnaissance occupée (8)"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "permission micro refusée (9)"
        10 -> "trop de demandes (10)"
        11 -> "service déconnecté (11)"
        12 -> "langue non prise en charge (12)"
        13 -> "langue indisponible (13)"
        14 -> "impossible de vérifier la langue (14)"
        15 -> "serveur déconnecté (15)"
        else -> "erreur $e"
    }

    private fun best(results: Bundle?): String {
        val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return ""
        return list.firstOrNull()?.trim() ?: ""
    }

    private val rl = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            listener.onStatus("J'écoute… (" + modeLabel(modes[modeIndex]) + (if (restarts > 0) ", reprise n°$restarts" else "") + ")")
        }
        override fun onBeginningOfSpeech() { heardSpeech = true }
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}

        override fun onError(error: Int) {
            if (!running) return
            val name = errorName(error)
            note("erreur : $name")
            errorCounts[name] = (errorCounts[name] ?: 0) + 1
            if (stopping) {
                if (partial.isNotBlank()) { segments.add(partial.trim()); partial = "" }
                finish(); return
            }
            val quick = System.currentTimeMillis() - sessionStart < 1200
            val nothingYet = segments.isEmpty() && partial.isBlank()
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    if (partial.isNotBlank()) { segments.add(partial.trim()); partial = "" }
                    if (quick && nothingYet) consecutiveQuickErrors++ else consecutiveQuickErrors = 0
                    // échecs immédiats répétés sans aucun mot : essayer un autre mode
                    if (consecutiveQuickErrors >= 2 && nothingYet && nextMode()) { consecutiveQuickErrors = 0; return }
                    restart(if (quick) 500 else 150)
                }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                    try { recognizer?.cancel() } catch (_: Exception) {}
                    if (nothingYet && quick && nextMode()) return
                    restart(500)
                }
                SpeechRecognizer.ERROR_CLIENT, 11, 15 -> {
                    if (nothingYet && nextMode()) return
                    restart(400)
                }
                12, 13, 14 -> {
                    if (nextMode()) return
                    listener.onStatus("Le français n'est pas disponible pour la reconnaissance Android ($name).")
                    restart(800)
                }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    listener.onStatus("Permission micro refusée.")
                    finish()
                }
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER,
                SpeechRecognizer.ERROR_AUDIO -> {
                    if (nothingYet && nextMode()) return
                    listener.onStatus("Erreur : $name")
                    restart(800)
                }
                else -> {
                    if (nothingYet && nextMode()) return
                    listener.onStatus("Erreur de reconnaissance : $name")
                    restart(600)
                }
            }
        }

        override fun onResults(results: Bundle?) {
            if (!running) return
            consecutiveQuickErrors = 0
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
