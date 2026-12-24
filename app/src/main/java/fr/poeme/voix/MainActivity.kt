package fr.poeme.voix

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var poems: List<Poem>
    private var poemIndex = 0
    private lateinit var regular: Typeface
    private lateinit var italic: Typeface
    private lateinit var bold: Typeface

    private lateinit var spinner: Spinner
    private lateinit var authorView: TextView
    private lateinit var radioAndroid: RadioButton
    private lateinit var radioVosk: RadioButton
    private lateinit var biasCheck: CheckBox
    private lateinit var methodInfo: TextView
    private lateinit var actionButton: Button
    private lateinit var statusView: TextView
    private lateinit var poemView: TextView
    private lateinit var resultBox: LinearLayout
    private lateinit var countsView: TextView
    private lateinit var legendView: TextView
    private lateinit var transcriptView: TextView
    private lateinit var historyBox: LinearLayout
    private lateinit var scroll: ScrollView

    private lateinit var androidRec: AndroidRecognizer
    private lateinit var vosk: VoskEngine

    private enum class State { IDLE, LISTENING, STOPPING }
    private var state = State.IDLE
    private var startedAt = 0L
    private var currentMethod = "android"
    private var currentBias = false
    private var liveTranscript = ""
    private var pendingStart = false

    private val ink = Color.parseColor("#2A2018")
    private val red = Color.parseColor("#B3261E")
    private val secondary = Color.parseColor("#6B5B45")
    private val pending = Color.parseColor("#9A8C74")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        regular = resources.getFont(R.font.crimson_text_regular)
        italic = resources.getFont(R.font.crimson_text_italic)
        bold = resources.getFont(R.font.crimson_text_semibold)
        poems = Poems.load(this)
        vosk = VoskEngine(this)
        androidRec = AndroidRecognizer(this, androidListener)
        buildUi()
        selectPoem(0)
        updateMethodInfo()
        renderHistory()
        // charge le modèle Vosk en arrière-plan (première fois : copie depuis l'APK)
        vosk.prepare(onReady = { if (radioVosk.isChecked) updateMethodInfo() },
            onError = { e -> if (radioVosk.isChecked) methodInfo.text = "Modèle Vosk : erreur de chargement ($e)" })
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
        handleDemo(intent)
    }

    /**
     * Réservé aux essais sur émulateur (adb) : affiche le résultat pour un texte « reconnu » fourni.
     * Ne fait rien si l'appli n'est pas débogable. Ne donne aucun résultat enregistré.
     */
    private fun handleDemo(intent: android.content.Intent?) {
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        val t = intent?.getStringExtra("demo_transcript") ?: return
        val method = intent.getStringExtra("demo_method") ?: "android"
        var res = Aligner.align(poems[poemIndex].lines, t)
        if (currentMethod == "vosk") res = VocabCheck.apply(res)
        showResult(res, t, intent.getLongExtra("demo_duration", 0L), method, false, poems[poemIndex].title)
        statusView.text = "Simulation (texte fourni par adb)."
        if (intent.getBooleanExtra("demo_scroll", false)) scroll.post { scroll.scrollTo(0, resultBox.bottom) }
    }

    // ---------- UI ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun tv(text: String = "", size: Float = 17f, color: Int = ink, face: Typeface? = null): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            typeface = face ?: regular
        }

    private fun buildUi() {
        scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#F6F0E1")) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(32))
        }
        scroll.addView(root)

        root.addView(tv("Poème Voix", 30f, Color.parseColor("#7A2E26"), bold))
        root.addView(tv("Appli de test : vérification vocale d’une récitation", 15f, secondary, italic))

        root.addView(tv("Poème", 15f, secondary).apply { setPadding(0, dp(14), 0, 0) })
        spinner = Spinner(this)
        val labels = poems.map { "${it.title} — ${it.author}" }
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { if (pos != poemIndex) selectPoem(pos) }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        root.addView(spinner)
        authorView = tv("", 16f, secondary, italic)
        root.addView(authorView)

        root.addView(tv("Méthode", 15f, secondary).apply { setPadding(0, dp(10), 0, 0) })
        val rg = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        radioAndroid = RadioButton(this).apply { text = "A — Android local"; textSize = 18f; typeface = regular; id = View.generateViewId() }
        radioVosk = RadioButton(this).apply { text = "B — Vosk local (hors ligne)"; textSize = 18f; typeface = regular; id = View.generateViewId() }
        rg.addView(radioAndroid); rg.addView(radioVosk)
        radioAndroid.isChecked = true
        rg.setOnCheckedChangeListener { _, _ -> updateMethodInfo() }
        root.addView(rg)

        biasCheck = CheckBox(this).apply {
            text = "Suggérer les mots du poème à Android (option, Android 13+)"
            textSize = 16f; typeface = regular
        }
        root.addView(biasCheck)
        methodInfo = tv("", 14f, secondary, italic)
        root.addView(methodInfo)

        actionButton = Button(this).apply {
            isAllCaps = false
            text = "Commencer la récitation"
            textSize = 19f
            typeface = bold
            setTextColor(Color.parseColor("#FFFBF2"))
            setBackgroundColor(Color.parseColor("#7A2E26"))
            setOnClickListener { onAction() }
        }
        root.addView(actionButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

        statusView = tv("", 15f, secondary, italic).apply { setPadding(0, dp(6), 0, 0) }
        root.addView(statusView)

        poemView = tv("", 21f, ink).apply {
            setPadding(dp(4), dp(14), dp(4), dp(8))
            setLineSpacing(dp(3).toFloat(), 1.05f)
        }
        root.addView(poemView)

        resultBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(Color.parseColor("#FBF7EC"))
            visibility = View.GONE
        }
        countsView = tv("", 17f, ink, bold)
        legendView = tv("", 14f, secondary, italic)
        transcriptView = tv("", 17f, ink).apply { setPadding(0, dp(6), 0, 0) }
        resultBox.addView(countsView)
        resultBox.addView(legendView)
        resultBox.addView(transcriptView)
        root.addView(resultBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        root.addView(tv("Derniers essais", 20f, Color.parseColor("#7A2E26"), bold).apply { setPadding(0, dp(20), 0, dp(4)) })
        historyBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(historyBox)

        setContentView(scroll)
    }

    private fun selectPoem(i: Int) {
        poemIndex = i
        val p = poems[i]
        authorView.text = p.author
        showPlainPoem()
        resultBox.visibility = View.GONE
        statusView.text = ""
    }

    private fun showPlainPoem() {
        val sb = SpannableStringBuilder()
        val words = Aligner.poemWords(poems[poemIndex].lines)
        for (w in words) w.state = WordState.CORRECT
        renderWords(sb, words, null, partial = true)
        poemView.text = sb
    }

    private fun updateMethodInfo() {
        if (radioVosk.isChecked) {
            biasCheck.visibility = View.GONE
            methodInfo.text = if (vosk.isReady) "Vosk : modèle français embarqué dans l’appli, tout est transcrit sur le téléphone, sans Internet."
            else "Vosk : préparation du modèle français (quelques secondes la première fois)…"
        } else {
            biasCheck.visibility = View.VISIBLE
            val dispo = androidRec.onDeviceAvailable
            methodInfo.text = (if (dispo) "Reconnaissance sur l’appareil : disponible sur ce téléphone. "
            else "Reconnaissance sur l’appareil : non disponible ici, le service Android sera utilisé. ") +
                "Même sur l’appareil, certains téléphones peuvent encore envoyer le son en ligne. " +
                "L’écoute reprend automatiquement après un silence, jusqu’à « Arrêter »."
        }
    }

    // ---------- actions ----------

    private fun onAction() {
        when (state) {
            State.IDLE -> startRecital()
            State.LISTENING -> stopRecital()
            State.STOPPING -> {}
        }
    }

    private fun startRecital() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingStart = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        currentMethod = if (radioVosk.isChecked) "vosk" else "android"
        currentBias = currentMethod == "android" && biasCheck.isChecked
        if (currentMethod == "android" && !androidRec.recognitionAvailable) {
            statusView.text = "Aucune reconnaissance vocale Android n’est disponible sur ce téléphone."
            return
        }
        if (currentMethod == "vosk" && !vosk.isReady) {
            statusView.text = "Le modèle Vosk se prépare encore, réessaie dans quelques secondes."
            vosk.prepare(onReady = { updateMethodInfo() }, onError = { e -> statusView.text = "Modèle Vosk : $e" })
            return
        }
        state = State.LISTENING
        liveTranscript = ""
        startedAt = SystemClock.elapsedRealtime()
        actionButton.text = "Arrêter"
        actionButton.setBackgroundColor(red)
        spinner.isEnabled = false
        radioAndroid.isEnabled = false; radioVosk.isEnabled = false; biasCheck.isEnabled = false
        resultBox.visibility = View.GONE
        showPlainPoem()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        statusView.text = "Démarrage…"
        if (currentMethod == "android") {
            val bias = if (currentBias) TextNorm.splitWords(poems[poemIndex].lines.joinToString(" ")).distinct() else null
            androidRec.start(bias)
        } else {
            vosk.start(poems[poemIndex].lines, voskListener)
        }
    }

    private fun stopRecital() {
        state = State.STOPPING
        statusView.text = "Fin de l’écoute…"
        actionButton.isEnabled = false
        if (currentMethod == "android") androidRec.stop() else vosk.stop()
    }

    private fun onLive(text: String, partialText: String) {
        if (state == State.IDLE) return
        liveTranscript = (text + " " + partialText).trim()
        // affichage en direct : les mots déjà récités sont colorés, la suite reste en gris
        val res = Aligner.align(poems[poemIndex].lines, liveTranscript, partial = true)
        val sb = SpannableStringBuilder()
        renderWords(sb, res.words, res.extraEnd, partial = true)
        poemView.text = sb
    }

    private fun onFinished(text: String, failure: String? = null, log: String = "", freeText: String? = null) {
        if (state == State.IDLE) return
        val duration = SystemClock.elapsedRealtime() - startedAt
        state = State.IDLE
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        actionButton.text = "Commencer la récitation"
        actionButton.setBackgroundColor(Color.parseColor("#7A2E26"))
        actionButton.isEnabled = true
        spinner.isEnabled = true
        radioAndroid.isEnabled = true; radioVosk.isEnabled = true; biasCheck.isEnabled = true
        val t = text.trim()
        lastFree = freeText
        lastLog = log
        if (t.isEmpty()) {
            // rien reconnu : ne pas peindre le poème comme si rien n'avait été récité
            showPlainPoem()
            resultBox.visibility = View.VISIBLE
            countsView.text = methodLabel(currentMethod, currentBias) + " · " + poems[poemIndex].title + "\n" +
                (failure ?: "Aucun mot reconnu.")
            countsView.setTextColor(red)
            legendView.text = if (currentMethod == "android")
                "La reconnaissance a échoué : le poème n'est pas noté. Le détail ci-dessous indique ce qui s'est passé."
            else "Aucun mot n'a été reconnu : le poème n'est pas noté."
            transcriptView.text = if (log.isBlank()) "" else "Détail :\n" + log
            statusView.text = "Échec de la reconnaissance."
            return
        }
        countsView.setTextColor(ink)
        var res = Aligner.align(poems[poemIndex].lines, t)
        if (currentMethod == "vosk") res = VocabCheck.apply(res)
        showResult(res, t, duration, currentMethod, currentBias, poems[poemIndex].title)
        if (t.isNotEmpty() || duration > 1500) {
            History.add(this, Attempt(System.currentTimeMillis(), poems[poemIndex].id, poems[poemIndex].title, currentMethod,
                currentBias, t, duration, res.correct, res.wrong, res.missing, res.extra, res.total))
            renderHistory()
        }
        statusView.text = if (t.isEmpty()) "Aucun mot reconnu." else "Terminé."
    }

    private var lastFree: String? = null
    private var lastLog: String = ""

    private fun methodLabel(m: String, bias: Boolean) = (if (m == "vosk") "B — Vosk" else "A — Android") + (if (bias) " (mots suggérés)" else "")

    private fun showResult(res: AlignmentResult, transcript: String, durationMs: Long, method: String, bias: Boolean, poemTitle: String) {
        val sb = SpannableStringBuilder()
        renderWords(sb, res.words, res.extraEnd, partial = false)
        poemView.text = sb
        resultBox.visibility = View.VISIBLE
        countsView.setTextColor(ink)
        val denom = res.evaluated
        val pct = if (denom > 0) (100.0 * res.correct / denom).toInt() else 0
        countsView.text = methodLabel(method, bias) + " · " + poemTitle + "\n" +
            "Justes : " + res.correct + " / " + denom + " (" + pct + " %)" +
            (if (res.notRecited > 0) "  — arrêt avant la fin : " + res.notRecited + " mots non récités, non comptés" else "") + "\n" +
            "Faux : " + res.wrong + "   ·   Oubliés : " + res.missing + "   ·   En trop : " + res.extra + "\n" +
            "Durée : " + formatDuration(durationMs)
        legendView.text = "En rouge : mot faux (souligné), oublié (barré) ou en trop (entre crochets). En gris : pas encore récité, ou mot absent du vocabulaire du modèle (non vérifiable)."
        transcriptView.text = SpannableStringBuilder().apply {
            fun label(x: String) {
                val s0 = length; append(x); setSpan(StyleSpan(Typeface.ITALIC), s0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(secondary), s0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            label(if (method == "vosk") "Texte reconnu (guidé par le poème) : " else "Texte reconnu : ")
            append(if (transcript.isBlank()) "(rien)" else transcript.replace("motinconnu", "[mot hors poème]"))
            val free = lastFree
            if (free != null) { append("\n"); label("Transcription libre Vosk : "); append(if (free.isBlank()) "(rien)" else free) }
            if (lastLog.isNotBlank() && method == "android") { append("\n"); label("Détail Android :\n"); append(lastLog) }
        }
    }

    private fun formatDuration(ms: Long): String {
        val s = (ms / 1000).toInt()
        return String.format(Locale.FRANCE, "%d min %02d s", s / 60, s % 60)
    }

    /** Écrit le poème vers par vers en colorant les mots selon leur état. */
    private fun renderWords(sb: SpannableStringBuilder, words: List<PoemWord>, extraEnd: List<String>?, partial: Boolean) {
        val lines = poems.getOrNull(poemIndex)?.lines ?: emptyList()
        var wi = 0
        for ((li, line) in lines.withIndex()) {
            if (li > 0) sb.append("\n")
            if (line.isBlank()) continue
            var first = true
            while (wi < words.size && words[wi].line == li) {
                val w = words[wi]
                if (w.extraBefore.isNotEmpty()) appendExtra(sb, w.extraBefore)
                val startBefore = sb.length
                sb.append(w.before)
                if (!first && w.before.isEmpty() && w.extraBefore.isEmpty()) { /* rien */ }
                val start = sb.length
                sb.append(w.core)
                val end = sb.length
                when (w.state) {
                    WordState.WRONG -> {
                        sb.setSpan(ForegroundColorSpan(red), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    WordState.MISSING -> {
                        sb.setSpan(ForegroundColorSpan(red), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    WordState.PENDING, WordState.NOT_RECITED, WordState.UNCHECKED -> sb.setSpan(ForegroundColorSpan(pending), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    WordState.CORRECT -> sb.setSpan(ForegroundColorSpan(ink), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                sb.append(w.after)
                first = false
                wi++
            }
        }
        if (!extraEnd.isNullOrEmpty()) { sb.append("  "); appendExtra(sb, extraEnd) }
    }

    private fun appendExtra(sb: SpannableStringBuilder, extra: List<String>) {
        val s = sb.length
        sb.append(" [" + extra.joinToString(" ") + "] ")
        sb.setSpan(ForegroundColorSpan(red), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(StyleSpan(Typeface.ITALIC), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(RelativeSizeSpan(0.85f), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun renderHistory() {
        historyBox.removeAllViews()
        val list = History.load(this)
        if (list.isEmpty()) {
            historyBox.addView(tv("Aucun essai pour l’instant.", 15f, secondary, italic))
            return
        }
        val fmt = SimpleDateFormat("d MMM HH:mm", Locale.FRANCE)
        for (a in list) {
            val row = tv("", 16f, ink).apply {
                text = "${fmt.format(Date(a.time))} · ${methodLabel(a.method, a.biasing)}\n${a.poemTitle} : ${a.correct}/${a.total} justes, " +
                    "${a.wrong} faux, ${a.missing} oubliés, ${a.extra} en trop · " + formatDuration(a.durationMs)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setBackgroundColor(Color.parseColor("#FBF7EC"))
                setOnClickListener { showAttempt(a) }
            }
            historyBox.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        }
        historyBox.addView(tv("Touche un essai pour le revoir.", 14f, secondary, italic))
        historyBox.addView(Button(this).apply {
            text = "Effacer les essais"
            isAllCaps = false
            textSize = 14f
            typeface = regular
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity).setMessage("Effacer tous les essais enregistrés ?")
                    .setPositiveButton("Effacer") { _, _ -> History.clear(this@MainActivity); renderHistory() }
                    .setNegativeButton("Annuler", null).show()
            }
        })
    }

    private fun showAttempt(a: Attempt) {
        if (state != State.IDLE) return
        val idx = poems.indexOfFirst { it.id == a.poemId }
        if (idx >= 0 && idx != poemIndex) { poemIndex = idx; spinner.setSelection(idx); authorView.text = poems[idx].author }
        lastFree = null; lastLog = ""
        var res = Aligner.align(poems[poemIndex].lines, a.transcript)
        if (a.method == "vosk") res = VocabCheck.apply(res)
        showResult(res, a.transcript, a.durationMs, a.method, a.biasing, a.poemTitle)
        statusView.text = "Essai rejoué depuis l’historique."
        scroll.post { scroll.smoothScrollTo(0, poemView.top) }
    }

    // ---------- callbacks reconnaissance ----------

    private val androidListener = object : AndroidRecognizer.Listener {
        override fun onTranscript(text: String, partial: String) = onLive(text, partial)
        override fun onStatus(message: String) { if (state != State.IDLE) statusView.text = message }
        override fun onStopped(text: String, failure: String?, log: String) = onFinished(text, failure, log)
    }

    private val voskListener = object : VoskEngine.Listener {
        override fun onStatus(message: String) { if (state != State.IDLE) statusView.text = message }
        override fun onStopped(guided: String, free: String) = onFinished(guided, null, "", free)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (ok && pendingStart) { pendingStart = false; startRecital() }
        else if (!ok) { pendingStart = false; statusView.text = "Il faut autoriser le micro pour écouter la récitation." }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleDemo(intent)
    }

    override fun onPause() {
        super.onPause()
        if (state == State.LISTENING) stopRecital()
    }

    override fun onDestroy() {
        androidRec.cancel()
        vosk.stop()
        super.onDestroy()
    }
}
