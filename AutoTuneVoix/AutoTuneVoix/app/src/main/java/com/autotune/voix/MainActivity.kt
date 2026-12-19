package com.autotune.voix

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.io.File

class MainActivity : Activity() {

    private val recorder = Recorder()
    private var recording = false
    private var original: FloatArray? = null
    private var tuned: FloatArray? = null
    private var sampleRate = 44100
    private var player: MediaPlayer? = null

    private lateinit var status: TextView
    private lateinit var btnRec: Button
    private lateinit var btnImport: Button
    private lateinit var btnApply: Button
    private lateinit var btnPlayOrig: Button
    private lateinit var btnPlayTuned: Button
    private lateinit var btnStop: Button
    private lateinit var btnSave: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var spKey: Spinner
    private lateinit var spScale: Spinner
    private lateinit var sbSpeed: SeekBar
    private lateinit var sbAmount: SeekBar
    private lateinit var lbSpeed: TextView
    private lateinit var lbAmount: TextView

    private val keyNames = arrayOf(
        "Do (C)", "Do# (C#)", "Ré (D)", "Ré# (D#)", "Mi (E)", "Fa (F)",
        "Fa# (F#)", "Sol (G)", "Sol# (G#)", "La (A)", "La# (A#)", "Si (B)"
    )

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 15f
        setPadding(0, dp(14), 0, dp(4))
    }

    private fun button(text: String, onClick: () -> Unit): Button = Button(this).apply {
        this.text = text
        setOnClickListener { onClick() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(40), dp(20), dp(24))
        }

        root.addView(TextView(this).apply {
            text = "AutoTune Voix"
            textSize = 26f
        })
        status = TextView(this).apply {
            text = "Enregistrez votre voix ou importez un fichier audio."
            textSize = 14f
            setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(status)

        btnRec = button("● Enregistrer") { onRecordClick() }
        btnImport = button("Importer un fichier audio") { pickFile() }
        root.addView(btnRec)
        root.addView(btnImport)

        root.addView(label("Tonalité de votre morceau"))
        spKey = Spinner(this)
        spKey.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, keyNames)
        root.addView(spKey)

        root.addView(label("Gamme"))
        spScale = Spinner(this)
        spScale.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item,
            ScaleType.values().map { it.label }
        )
        root.addView(spScale)

        lbSpeed = label("")
        root.addView(lbSpeed)
        sbSpeed = SeekBar(this).apply { max = 200; progress = 20 }
        root.addView(sbSpeed)

        lbAmount = label("")
        root.addView(lbAmount)
        sbAmount = SeekBar(this).apply { max = 100; progress = 100 }
        root.addView(sbAmount)

        val listener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { updateLabels() }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        }
        sbSpeed.setOnSeekBarChangeListener(listener)
        sbAmount.setOnSeekBarChangeListener(listener)
        updateLabels()

        btnApply = button("Appliquer l'auto-tune") { applyTune() }
        root.addView(btnApply)
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        root.addView(progressBar)

        btnPlayOrig = button("▶ Écouter l'original") { play("original.wav") }
        btnPlayTuned = button("▶ Écouter la version corrigée") { play("tuned.wav") }
        btnStop = button("■ Stop") { stopPlayback() }
        btnSave = button("Enregistrer en WAV (dossier Musique)") { saveTuned() }
        root.addView(btnPlayOrig)
        root.addView(btnPlayTuned)
        root.addView(btnStop)
        root.addView(btnSave)

        setContentView(ScrollView(this).apply { addView(root) })
        refreshButtons()
    }

    private fun updateLabels() {
        val sp = sbSpeed.progress
        val desc = when {
            sp == 0 -> "instantané, effet robot"
            sp < 30 -> "très rapide"
            sp < 100 -> "rapide"
            else -> "doux, naturel"
        }
        lbSpeed.text = "Vitesse de correction : $sp ms ($desc)"
        lbAmount.text = "Intensité : ${sbAmount.progress} %"
    }

    private fun refreshButtons() {
        val has = original != null
        btnApply.isEnabled = has && !recording
        btnPlayOrig.isEnabled = has && !recording
        btnPlayTuned.isEnabled = tuned != null
        btnSave.isEnabled = tuned != null
        btnImport.isEnabled = !recording
    }

    // ---------------- Enregistrement ----------------

    private fun onRecordClick() {
        if (!recording) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            } else {
                startRec()
            }
        } else {
            stopRec()
        }
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (code == 1 && results.isNotEmpty() && results[0] == PackageManager.PERMISSION_GRANTED) {
            startRec()
        } else {
            Toast.makeText(this, "Permission micro refusée", Toast.LENGTH_LONG).show()
        }
    }

    private fun startRec() {
        stopPlayback()
        recorder.start()
        recording = true
        btnRec.text = "■ Arrêter l'enregistrement"
        status.text = "Enregistrement en cours… (utilisez un casque filaire)"
        refreshButtons()
    }

    private fun stopRec() {
        val data = recorder.stop()
        recording = false
        btnRec.text = "● Enregistrer"
        sampleRate = recorder.sampleRate
        setOriginal(data, sampleRate)
    }

    // ---------------- Import ----------------

    private fun pickFile() {
        val i = Intent(Intent.ACTION_GET_CONTENT).apply { type = "audio/*" }
        startActivityForResult(Intent.createChooser(i, "Choisir un audio"), 2)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == 2 && resultCode == RESULT_OK && uri != null) {
            status.text = "Lecture du fichier…"
            Thread {
                try {
                    val (samples, sr) = AudioDecoder.decode(this, uri)
                    runOnUiThread { setOriginal(samples, sr) }
                } catch (e: Throwable) {
                    runOnUiThread { status.text = "Import impossible : ${e.message}" }
                }
            }.start()
        }
    }

    private fun setOriginal(data: FloatArray, sr: Int) {
        sampleRate = sr
        original = data
        tuned = null
        val secs = data.size.toFloat() / sr
        status.text = "Audio prêt : %.1f s. Réglez la gamme puis appuyez sur « Appliquer ».".format(secs)
        Thread {
            Wav.write(File(cacheDir, "original.wav"), data, sr)
            runOnUiThread { refreshButtons() }
        }.start()
        refreshButtons()
    }

    // ---------------- Traitement ----------------

    private fun applyTune() {
        val src = original ?: return
        stopPlayback()
        val params = TuneParams(
            spKey.selectedItemPosition,
            ScaleType.values()[spScale.selectedItemPosition],
            sbSpeed.progress.toFloat(),
            sbAmount.progress / 100f
        )
        btnApply.isEnabled = false
        progressBar.progress = 0
        progressBar.visibility = View.VISIBLE
        status.text = "Analyse et correction en cours…"
        val sr = sampleRate
        Thread {
            try {
                val res = AutoTuneEngine.process(src, sr, params) { p ->
                    runOnUiThread { progressBar.progress = (p * 100).toInt() }
                }
                Wav.write(File(cacheDir, "tuned.wav"), res, sr)
                tuned = res
                runOnUiThread {
                    progressBar.visibility = View.GONE
                    status.text = "Terminé ! Comparez l'original et la version corrigée."
                    refreshButtons()
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    progressBar.visibility = View.GONE
                    status.text = "Erreur : ${e.message}"
                    refreshButtons()
                }
            }
        }.start()
    }

    // ---------------- Lecture ----------------

    private fun play(name: String) {
        stopPlayback()
        val f = File(cacheDir, name)
        if (!f.exists()) return
        try {
            val mp = MediaPlayer()
            mp.setDataSource(f.absolutePath)
            mp.prepare()
            mp.setOnCompletionListener {
                it.release()
                if (player === it) player = null
            }
            mp.start()
            player = mp
        } catch (e: Throwable) {
            status.text = "Lecture impossible : ${e.message}"
        }
    }

    private fun stopPlayback() {
        player?.let {
            try { it.stop() } catch (_: Throwable) {}
            it.release()
        }
        player = null
    }

    // ---------------- Sauvegarde ----------------

    private fun saveTuned() {
        val f = File(cacheDir, "tuned.wav")
        if (!f.exists()) return
        try {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, "voix_corrigee_${System.currentTimeMillis()}.wav")
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/x-wav")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/AutoTuneVoix")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)!!
            contentResolver.openOutputStream(uri)!!.use { out ->
                f.inputStream().use { it.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
            Toast.makeText(this, "Enregistré dans Musique/AutoTuneVoix", Toast.LENGTH_LONG).show()
        } catch (e: Throwable) {
            status.text = "Sauvegarde impossible : ${e.message}"
        }
    }

    override fun onDestroy() {
        stopPlayback()
        super.onDestroy()
    }
}
