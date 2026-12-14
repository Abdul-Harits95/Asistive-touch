package com.gamepanel.app

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Mesin chat untuk tombol AI: ChatGPT, Claude, Gemini, Groq, atau OpenRouter lewat API resmi.
 * Penyedia, API key, dan model diisi di aplikasi (Pengaturan AI) dan disimpan di penyimpanan pribadi aplikasi.
 */
object AiClient {
    const val OPENAI = "openai"
    const val ANTHROPIC = "anthropic"
    const val GEMINI = "gemini"
    const val GROQ = "groq"
    const val OPENROUTER = "openrouter"

    /** Urutan sama dengan daftar di dialog Pengaturan AI. */
    val PROVIDERS = listOf(OPENAI, ANTHROPIC, GEMINI, GROQ, OPENROUTER)
    val NAMES = listOf("OpenAI (ChatGPT)", "Anthropic (Claude)", "Google (Gemini)", "Groq", "OpenRouter")
    private val SHORT = mapOf(OPENAI to "ChatGPT", ANTHROPIC to "Claude", GEMINI to "Gemini", GROQ to "Groq", OPENROUTER to "OpenRouter")
    private val DEFAULT_MODEL = mapOf(
        OPENAI to "gpt-4o-mini",
        ANTHROPIC to "claude-haiku-5-5",
        GEMINI to "gemini-2.5-flash",
        GROQ to "llama-3.3-70b-versatile",
        OPENROUTER to "openrouter/auto"
    )
    // Gemini, Groq, dan OpenRouter memakai format OpenAI (chat/completions).
    private val OPENAI_URL = mapOf(
        OPENAI to "https://api.openai.com/v1/chat/completions",
        GEMINI to "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
        GROQ to "https://api.groq.com/openai/v1/chat/completions",
        OPENROUTER to "https://openrouter.ai/api/v1/chat/completions"
    )

    class Config(val provider: String, val key: String, val model: String)

    /** Satu pesan percakapan; [images] berisi gambar JPEG base64 yang dilampirkan. */
    class Msg(val role: String, val text: String, val images: List<String> = emptyList())

    private const val MAX_IMAGES = 5
    private const val GROQ_VISION = "meta-llama/llama-4-scout-17b-16e-instruct"

    /** Batasi jumlah gambar yang ikut terkirim: yang terbaru dipertahankan. */
    private fun imagesPerMessage(history: List<Msg>): List<List<String>> {
        var left = MAX_IMAGES
        val out = ArrayList<List<String>>()
        for (m in history.asReversed()) {
            val keep = m.images.take(left)
            left -= keep.size
            out.add(keep)
        }
        return out.asReversed()
    }

    private const val SYSTEM =
        "Kamu adalah asisten AI di panel cepat HP Android. Jawab singkat, jelas, dan dalam bahasa yang dipakai pengguna. " +
            "Layar kecil: hindari tabel dan judul besar; boleh pakai **tebal** dan daftar dengan tanda -. " +
            "JANGAN memakai LaTeX (tanpa \\( \\), \\[ \\], $, \\frac, \\times, dll.). Tulis rumus dan matematika dengan teks biasa/simbol Unicode, " +
            "mis. 2²⁰, x², √5, ×, ÷, ½, a/b, ≤, π, dan pecahan seperti (a+b)/c.\n\n" +
            "MEMBUAT FILE: jika pengguna meminta dibuatkan file/dokumen/laporan/tabel/kode untuk disimpan " +
            "(misalnya Word, Excel, PDF, CSV, teks, HTML, JSON, atau skrip), tulis isi lengkap tiap file di dalam blok persis seperti ini, " +
            "tanpa pagar kode ``` di sekeliling blok:\n" +
            "[[FILE: nama_file.ext]]\n(isi file)\n[[/FILE]]\n" +
            "Satu blok untuk satu file. Aplikasi mengubah blok itu menjadi file yang bisa disimpan dan dibagikan, jadi jangan menyalin ulang " +
            "isinya di luar blok dan jangan menjelaskan format blok ini; cukup tambahkan satu-dua kalimat singkat di luar blok. " +
            "Isi per ekstensi: .docx = teks Markdown sederhana (# judul, ## subjudul, daftar dengan -, **tebal**); " +
            ".xlsx = data CSV (satu baris per baris, dipisah koma; sel yang diawali = menjadi rumus Excel, mis. =SUM(B2:B10)); " +
            ".pdf = teks Markdown sederhana; ekstensi lain (txt, md, csv, json, html, py, dll.) = isi file apa adanya. " +
            "Format .pptx belum didukung: tawarkan .docx atau .pdf. " +
            "Isi file boleh panjang dan lengkap. Jangan membuat blok file kalau pengguna tidak meminta file."

    fun defaultModel(provider: String) = DEFAULT_MODEL[provider] ?: DEFAULT_MODEL.getValue(OPENAI)

    fun keyPref(provider: String) = "ai_key_$provider"
    fun modelPref(provider: String) = "ai_model_$provider"

    /** Key & model disimpan per penyedia. Data lama (ai_key / ai_model) dipakai untuk penyedia yang aktif saat itu. */
    fun savedKey(prefs: SharedPreferences, provider: String): String {
        val v = prefs.getString(keyPref(provider), null)
        if (v != null) return v
        return if (currentProvider(prefs) == provider) prefs.getString("ai_key", "") ?: "" else ""
    }

    fun savedModel(prefs: SharedPreferences, provider: String): String {
        val v = prefs.getString(modelPref(provider), null)
        if (v != null) return v
        return if (currentProvider(prefs) == provider) prefs.getString("ai_model", "") ?: "" else ""
    }

    fun currentProvider(prefs: SharedPreferences): String {
        val p = prefs.getString("ai_provider", OPENAI) ?: OPENAI
        return if (p in PROVIDERS) p else OPENAI
    }

    fun config(prefs: SharedPreferences): Config {
        val p = currentProvider(prefs)
        val m = savedModel(prefs, p).trim().ifEmpty { defaultModel(p) }
        return Config(p, savedKey(prefs, p).trim(), m)
    }

    fun label(cfg: Config) = (SHORT[cfg.provider] ?: "AI") + " · " + cfg.model

    /** Kirim riwayat percakapan dan kembalikan jawabannya. Memblokir thread, jangan panggil dari thread utama. */
    fun chat(cfg: Config, history: List<Msg>): String {
        if (cfg.key.isEmpty()) throw IOException("API key belum diisi")
        return try {
            if (cfg.provider == ANTHROPIC) claude(cfg, history) else gpt(cfg, history)
        } catch (e: java.net.UnknownHostException) {
            throw IOException("Tidak ada koneksi internet")
        } catch (e: java.net.SocketTimeoutException) {
            throw IOException("Waktu habis, coba lagi")
        }
    }

    private fun gpt(cfg: Config, history: List<Msg>): String {
        val imgs = imagesPerMessage(history)
        val hasImages = imgs.any { it.isNotEmpty() }
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", SYSTEM))
        for ((i, m) in history.withIndex()) {
            val content: Any = if (imgs[i].isEmpty()) m.text else JSONArray().apply {
                put(JSONObject().put("type", "text").put("text", m.text))
                for (b64 in imgs[i]) put(
                    JSONObject().put("type", "image_url")
                        .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64"))
                )
            }
            msgs.put(JSONObject().put("role", m.role).put("content", content))
        }
        // model bawaan Groq tidak bisa membaca gambar
        val model = if (hasImages && cfg.provider == GROQ && cfg.model == DEFAULT_MODEL[GROQ]) GROQ_VISION else cfg.model
        val body = JSONObject().put("model", model).put("messages", msgs).toString()
        val url = OPENAI_URL[cfg.provider] ?: OPENAI_URL.getValue(OPENAI)
        val res = JSONObject(post(url, mapOf("Authorization" to "Bearer ${cfg.key}"), body))
        return res.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content").trim()
            .ifEmpty { "(jawaban kosong)" }
    }

    private fun claude(cfg: Config, history: List<Msg>): String {
        val imgs = imagesPerMessage(history)
        val msgs = JSONArray()
        for ((i, m) in history.withIndex()) {
            val content: Any = if (imgs[i].isEmpty()) m.text else JSONArray().apply {
                for (b64 in imgs[i]) put(
                    JSONObject().put("type", "image").put(
                        "source", JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", b64)
                    )
                )
                put(JSONObject().put("type", "text").put("text", m.text))
            }
            msgs.put(JSONObject().put("role", m.role).put("content", content))
        }
        val body = JSONObject().put("model", cfg.model).put("max_tokens", 4096).put("system", SYSTEM)
            .put("messages", msgs).toString()
        val res = JSONObject(
            post(
                "https://api.anthropic.com/v1/messages",
                mapOf("x-api-key" to cfg.key, "anthropic-version" to "2023-06-01"),
                body
            )
        )
        val parts = res.getJSONArray("content")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            if (p.optString("type") == "text") sb.append(p.optString("text"))
        }
        return sb.toString().trim().ifEmpty { "(jawaban kosong)" }
    }

    // ---------- suara jadi teks ----------
    private val STT = listOf(GROQ, OPENAI, GEMINI, OPENROUTER)

    private fun sttPick(prefs: SharedPreferences): Pair<String, String>? {
        val order = (listOf(currentProvider(prefs)) + STT).distinct().filter { it in STT }
        for (p in order) {
            val k = savedKey(prefs, p).trim()
            if (k.isNotEmpty()) return p to k
        }
        return null
    }

    /** True kalau ada API key penyedia yang bisa mengubah suara jadi teks (Groq, OpenAI, Gemini, atau OpenRouter). */
    fun canTranscribe(prefs: SharedPreferences) = sttPick(prefs) != null

    /** Ubah rekaman WAV jadi teks. Jalankan di thread latar. */
    fun transcribe(prefs: SharedPreferences, wav: ByteArray): String {
        val (provider, key) = sttPick(prefs) ?: throw IOException("API key untuk input suara belum diisi")
        return try {
            when (provider) {
                GROQ -> whisper("https://api.groq.com/openai/v1/audio/transcriptions", key, "whisper-large-v3-turbo", wav)
                OPENAI -> whisper("https://api.openai.com/v1/audio/transcriptions", key, "whisper-1", wav)
                GEMINI -> audioChat(OPENAI_URL.getValue(GEMINI), key, "gemini-2.5-flash", wav)
                else -> audioChat(OPENAI_URL.getValue(OPENROUTER), key, "google/gemini-2.5-flash", wav)
            }
        } catch (e: java.net.UnknownHostException) {
            throw IOException("Tidak ada koneksi internet")
        } catch (e: java.net.SocketTimeoutException) {
            throw IOException("Waktu habis, coba lagi")
        }
    }

    private fun whisper(url: String, key: String, model: String, wav: ByteArray): String {
        val boundary = "----gs" + System.nanoTime()
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15000
            conn.readTimeout = 60000
            conn.doOutput = true
            conn.setRequestProperty("Authorization", "Bearer $key")
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            conn.outputStream.use { o ->
                fun field(name: String, value: String) = o.write(
                    "--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray()
                )
                field("model", model)
                field("response_format", "json")
                o.write(
                    ("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"voice.wav\"\r\n" +
                        "Content-Type: audio/wav\r\n\r\n").toByteArray()
                )
                o.write(wav)
                o.write("\r\n--$boundary--\r\n".toByteArray())
            }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IOException("HTTP $code: " + errorMessage(text))
            return JSONObject(text).optString("text").trim()
        } finally {
            conn.disconnect()
        }
    }

    // Gemini dan OpenRouter menerima audio lewat chat (input_audio)
    private fun audioChat(url: String, key: String, model: String, wav: ByteArray): String {
        val b64 = android.util.Base64.encodeToString(wav, android.util.Base64.NO_WRAP)
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text",
                "Tuliskan ulang ucapan dalam audio ini persis apa adanya, dalam bahasa yang diucapkan. Balas hanya dengan teksnya, tanpa tambahan apa pun."))
            .put(JSONObject().put("type", "input_audio")
                .put("input_audio", JSONObject().put("data", b64).put("format", "wav")))
        val body = JSONObject().put("model", model)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            .toString()
        val res = JSONObject(post(url, mapOf("Authorization" to "Bearer $key"), body))
        return res.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content").trim()
    }

    private fun post(url: String, headers: Map<String, String>, body: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15000
            conn.readTimeout = 90000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IOException("HTTP $code: " + errorMessage(text))
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun errorMessage(text: String): String = try {
        val e = JSONObject(text).opt("error")
        when (e) {
            is JSONObject -> e.optString("message", text)
            is String -> e
            else -> text
        }.take(200)
    } catch (ex: Exception) { text.take(200) }
}
