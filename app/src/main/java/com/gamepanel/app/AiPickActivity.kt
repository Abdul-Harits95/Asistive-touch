package com.gamepanel.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * Activity transparan untuk jendela AI: memilih foto/file, memotret dengan kamera, atau input suara (dialog suara Google).
 * Jendela chat disembunyikan selama activity ini tampil (overlay akan menutupinya) dan dibuka lagi setelah selesai.
 */
class AiPickActivity : Activity() {

    companion object {
        const val EXTRA_MODE = "ai_mode"
        const val MODE_CAMERA = "camera"
        const val MODE_PHOTO = "photo"
        const val MODE_FILE = "file"
        const val MODE_MIC = "mic"
        private const val REQ_PICK = 21
        private const val REQ_CAM = 22
        private const val REQ_MIC = 23
        private const val REQ_MIC_PERM = 24
        private const val RATE = 16000
        private const val MAX_REC_MS = 60_000L
        private const val MAX = 4
    }

    private var camPath: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AiBridge.pickShown = true
        camPath = savedInstanceState?.getString("cam")
        if (savedInstanceState != null) return
        when (intent.getStringExtra(EXTRA_MODE)) {
            MODE_PHOTO -> pick(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*"))
            MODE_FILE -> pick(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), Intent(Intent.ACTION_GET_CONTENT).setType("*/*"))
            MODE_CAMERA -> camera()
            MODE_MIC -> speech()
            else -> finish()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("cam", camPath)
    }

    // Coba pemilih utama, lalu cadangan kalau HP tidak punya aplikasi untuk itu.
    @Suppress("DEPRECATION")
    private fun pick(primary: Intent, fallback: Intent) {
        for (i in listOf(primary, fallback)) {
            i.addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                startActivityForResult(i, REQ_PICK)
                return
            } catch (e: ActivityNotFoundException) {
                // coba yang berikutnya
            } catch (e: SecurityException) {
                // coba yang berikutnya
            }
        }
        toast("Tidak ada aplikasi pemilih file")
        finish()
    }

    // Input suara. Utama: dialog suara Google. Kalau HP tidak punya layanan itu, rekam suara sendiri lalu ubah jadi teks
    // lewat API (Groq/OpenAI Whisper, Gemini, atau OpenRouter) memakai API key yang sudah diisi di Pengaturan AI.
    // Keduanya berjalan di activity yang tampil di depan, jadi mikrofon boleh dipakai walau game ada di belakang.
    @Suppress("DEPRECATION")
    private fun speech() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Bicara sekarang…")
        if (i.resolveActivity(packageManager) == null) { recordFallback(); return }
        try {
            startActivityForResult(i, REQ_MIC)
        } catch (e: ActivityNotFoundException) {
            recordFallback()
        } catch (e: SecurityException) {
            recordFallback()
        }
    }

    // ---------- rekam sendiri + transkripsi ----------
    private var rec: AudioRecord? = null
    private var recThread: Thread? = null
    @Volatile private var recording = false
    private var recDialog: AlertDialog? = null
    private val pcm = ByteArrayOutputStream()

    private fun recordFallback() {
        val prefs = getSharedPreferences("game_panel", MODE_PRIVATE)
        if (!AiClient.canTranscribe(prefs)) {
            toast("Input suara butuh API key Groq, OpenAI, Gemini, atau OpenRouter. Isi di Pengaturan AI.")
            finish()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC_PERM)
            return
        }
        startRecording()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_MIC_PERM) return
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) startRecording()
        else { toast("Izin mikrofon ditolak"); finish() }
    }

    private fun startRecording() {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE))
        } catch (e: Exception) { null }
        if (r == null || r.state != AudioRecord.STATE_INITIALIZED) {
            r?.release()
            toast("Mikrofon tidak bisa dibuka (dipakai aplikasi lain?)")
            finish()
            return
        }
        pcm.reset()
        rec = r
        recording = true
        try { r.startRecording() } catch (e: Exception) {
            recording = false; r.release(); rec = null
            toast("Mikrofon tidak bisa dimulai"); finish(); return
        }
        recThread = Thread {
            val buf = ByteArray(4096)
            val end = System.currentTimeMillis() + MAX_REC_MS
            while (recording && System.currentTimeMillis() < end) {
                val n = r.read(buf, 0, buf.size)
                if (n > 0) synchronized(pcm) { pcm.write(buf, 0, n) } else if (n < 0) break
            }
            if (recording) runOnUiThread { stopAndTranscribe() } // batas waktu tercapai
        }.also { it.start() }
        recDialog = AlertDialog.Builder(this)
            .setTitle("🎙 Merekam…")
            .setMessage("Bicara sekarang, lalu ketuk Selesai.")
            .setCancelable(false)
            .setPositiveButton("Selesai") { _, _ -> stopAndTranscribe() }
            .setNegativeButton("Batal") { _, _ -> cancelRecording(); finish() }
            .show()
    }

    private fun releaseRecorder() {
        recording = false
        runCatching { recThread?.join(600) }
        recThread = null
        rec?.let { runCatching { it.stop() }; runCatching { it.release() } }
        rec = null
        runCatching { recDialog?.dismiss() }
        recDialog = null
    }

    private fun cancelRecording() = releaseRecorder()

    private fun stopAndTranscribe() {
        if (rec == null) return
        releaseRecorder()
        val data = synchronized(pcm) { pcm.toByteArray() }
        if (data.size < RATE) { toast("Suara terlalu pendek"); finish(); return } // kurang dari 0,5 detik
        toast("Mengubah suara jadi teks…")
        val wav = wavOf(data)
        val prefs = getSharedPreferences("game_panel", MODE_PRIVATE)
        Thread {
            var text: String? = null
            var err: String? = null
            try { text = AiClient.transcribe(prefs, wav) } catch (e: Exception) { err = e.message ?: "Gagal mengubah suara" }
            val said = text
            val failed = err
            runOnUiThread {
                if (!said.isNullOrBlank()) AiBridge.sink?.speechResult(said.trim())
                else toast(failed ?: "Suara tidak terdengar")
                finish()
            }
        }.start()
    }

    private fun wavOf(pcm: ByteArray): ByteArray {
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        h.put("data".toByteArray()).putInt(pcm.size)
        val out = ByteArrayOutputStream(44 + pcm.size)
        out.write(h.array())
        out.write(pcm)
        return out.toByteArray()
    }

    @Suppress("DEPRECATION")
    private fun camera() {
        try {
            val dir = File(cacheDir, "ai").apply { mkdirs() }
            val f = File(dir, "cam_${System.currentTimeMillis()}.jpg")
            camPath = f.absolutePath
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
            val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                .putExtra(MediaStore.EXTRA_OUTPUT, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            i.clipData = ClipData.newRawUri("", uri)
            startActivityForResult(i, REQ_CAM)
        } catch (e: ActivityNotFoundException) {
            toast("Aplikasi kamera tidak ditemukan")
            finish()
        } catch (e: Exception) {
            toast("Kamera gagal dibuka")
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) {
            if (requestCode == REQ_CAM) camPath?.let { File(it).delete() }
            finish()
            return
        }
        when (requestCode) {
            REQ_PICK -> {
                val uris = ArrayList<Uri>()
                data?.clipData?.let { c -> for (i in 0 until c.itemCount) c.getItemAt(i).uri?.let { uris.add(it) } }
                if (uris.isEmpty()) data?.data?.let { uris.add(it) }
                process(uris, null)
            }
            REQ_CAM -> {
                val f = camPath?.let { File(it) }
                if (f != null && f.exists() && f.length() > 0) {
                    process(listOf(FileProvider.getUriForFile(this, "$packageName.fileprovider", f)), f)
                } else finish()
            }
            REQ_MIC -> {
                val said = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                if (!said.isNullOrBlank()) AiBridge.sink?.speechResult(said.trim())
                else toast("Suara tidak terdengar")
                finish()
            }
            else -> finish()
        }
    }

    // Dibaca selagi activity hidup, supaya izin baca URI dari pemilih file masih berlaku.
    private fun process(uris: List<Uri>, temp: File?) {
        if (uris.isEmpty()) { finish(); return }
        toast("Memproses…")
        val app = applicationContext
        Thread {
            val ok = ArrayList<AiAttachment>()
            val errs = ArrayList<String>()
            for (u in uris.take(MAX)) {
                try { ok.add(AiAttach.load(app, u)) } catch (e: Exception) { errs.add(e.message ?: "Gagal membaca file") }
                catch (e: OutOfMemoryError) { errs.add("File terlalu besar untuk diproses") }
            }
            val err = if (errs.isEmpty()) null else errs.joinToString("\n")
            temp?.delete()
            runOnUiThread {
                ok.forEach { AiBridge.sink?.addAttachment(it) }
                err?.let { toast(it) }
                finish()
            }
        }.start()
    }

    private fun toast(s: String) = Toast.makeText(applicationContext, s, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        if (rec != null) releaseRecorder()
        super.onDestroy()
        if (isFinishing) AiBridge.reopen?.invoke()
    }
}
