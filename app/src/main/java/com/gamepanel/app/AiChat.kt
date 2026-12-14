package com.gamepanel.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

/**
 * Jendela chat AI dengan tampilan gelap bergaya Asistive touch MOD. Jawaban datang dari ChatGPT, Claude, Gemini,
 * Groq, atau OpenRouter (lihat [AiClient]). Mendukung lampiran foto/kamera/dokumen, input suara, keyboard
 * bawaan ([AiKeyboard]) dengan salin/tempel, dan file hasil buatan AI ([AiFiles]).
 * Riwayat percakapan disimpan di memori selama layanan berjalan.
 *
 * Pemilih foto/file, kamera, dan input suara dijalankan lewat [onPick] (jendela ini disembunyikan sementara
 * dan dibuka lagi oleh layanan setelah [AiPickActivity] selesai).
 */
@SuppressLint("ClickableViewAccessibility")
class AiChat(
    ctx: Context,
    private val prefs: SharedPreferences,
    private val onPick: (String) -> Unit,
    private val onClose: () -> Unit
) : LinearLayout(ctx) {

    private companion object {
        val TEXT = Color.parseColor("#F2F2F7")
        val MUTED = Color.parseColor("#8E8E93")
        val BLUE = Color.parseColor("#0A84FF")
        val GRAY = Color.parseColor("#3A3A3C")
        val RED = Color.parseColor("#FF453A")
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val MAX_HISTORY = 20
        const val MAX_ATT = 4
    }

    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).roundToInt()

    private val history = ArrayList<AiClient.Msg>()
    private val pending = ArrayList<AiAttachment>()
    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
    private val input = EditText(ctx)
    private val sub = TextView(ctx)
    private val strip = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private val stripScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; visibility = View.GONE }
    private val menu = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
    private val plus = TextView(ctx)
    private val mic = TextView(ctx)
    private lateinit var kbd: AiKeyboard
    private var kbOn: Boolean? = null
    private val saved = HashMap<AiOutFile, AiFiles.Saved>()
    private var busy = false

    private fun shape(fill: Int, r: Int, stroke: Int = Color.TRANSPARENT, sw: Int = 0) = GradientDrawable().apply {
        setColor(fill); cornerRadius = r.toFloat(); if (sw > 0) setStroke(sw, stroke)
    }

    private fun circle(fill: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fill) }

    private fun round(v: View, r: Int) {
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, o: Outline) { o.setRoundRect(0, 0, view.width, view.height, r.toFloat()) }
        }
        v.clipToOutline = true
    }

    private fun toast(s: String) = Toast.makeText(context.applicationContext, s, Toast.LENGTH_SHORT).show()

    init {
        AiBridge.sink = this
        orientation = LinearLayout.VERTICAL
        background = shape(Color.argb(244, 30, 30, 34), dp(26), Color.argb(40, 255, 255, 255), dp(1))
        setPadding(dp(12), dp(10), dp(12), dp(10))

        // kepala: judul + model, tombol Baru dan tutup
        val head = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        val titles = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(ctx).apply {
                text = "AI"; setTextColor(TEXT); textSize = 17f; typeface = Typeface.DEFAULT_BOLD
            })
            sub.apply { setTextColor(MUTED); textSize = 11f; maxLines = 1 }
            addView(sub)
        }
        head.addView(titles, LinearLayout.LayoutParams(0, WRAP, 1f))
        head.addView(TextView(ctx).apply {
            text = "Baru"; setTextColor(BLUE); textSize = 14f
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { clearChat() }
        })
        head.addView(TextView(ctx).apply {
            text = "✕"; setTextColor(MUTED); textSize = 18f
            setPadding(dp(10), dp(4), dp(4), dp(4))
            setOnClickListener { onClose() }
        })
        addView(head, LinearLayout.LayoutParams(MATCH, WRAP))

        scroll.addView(list, ViewGroup.LayoutParams(MATCH, WRAP))
        addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(6); bottomMargin = dp(8) })

        // lampiran yang menunggu dikirim
        stripScroll.addView(strip, ViewGroup.LayoutParams(WRAP, WRAP))
        addView(stripScroll, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(6) })

        // menu lampiran: Kamera, Foto, File
        fun item(label: String, mode: String) = TextView(ctx).apply {
            text = label; setTextColor(TEXT); textSize = 13f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = shape(Color.argb(60, 255, 255, 255), dp(16))
            setOnClickListener { pickWith(mode) }
        }
        val gap = LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(8) }
        menu.addView(item("📷  Kamera", AiPickActivity.MODE_CAMERA), gap)
        menu.addView(item("🖼  Foto", AiPickActivity.MODE_PHOTO), gap)
        menu.addView(item("📄  File", AiPickActivity.MODE_FILE), gap)
        addView(menu, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(6) })

        // baris ketik: + [kolom ketik] mikrofon kirim
        val row = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        plus.apply {
            text = "+"; setTextColor(TEXT); textSize = 22f; gravity = Gravity.CENTER
            background = circle(Color.argb(60, 255, 255, 255))
            setOnClickListener { toggleMenu() }
        }
        row.addView(plus, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(6) })

        input.apply {
            hint = "Tanya sesuatu…"
            setHintTextColor(MUTED); setTextColor(TEXT); textSize = 14.5f
            background = shape(Color.argb(60, 255, 255, 255), dp(20))
            setPadding(dp(14), dp(9), dp(14), dp(9))
            maxLines = 4
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            // keyboard HP tidak dipakai: mengetik lewat AiKeyboard di bawah
            setShowSoftInputOnFocus(false)
            setOnTouchListener { _, e ->
                if (e.action == MotionEvent.ACTION_UP) setKb(true)
                false
            }
        }
        row.addView(input, LinearLayout.LayoutParams(0, WRAP, 1f))

        mic.apply {
            text = "🎙"; textSize = 17f; gravity = Gravity.CENTER
            background = circle(Color.argb(60, 255, 255, 255))
            setOnClickListener { startMic() }
        }
        row.addView(mic, LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(6) })

        row.addView(TextView(ctx).apply {
            text = "↑"; setTextColor(Color.WHITE); textSize = 20f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = circle(BLUE)
            setOnClickListener { send() }
        }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(6) })
        addView(row, LinearLayout.LayoutParams(MATCH, WRAP))

        kbd = AiKeyboard(ctx, input, { startMic() }, { setKb(false) })
        addView(kbd, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })

        addBubble(
            "Halo! Tanyakan apa saja. Lampirkan foto atau dokumen lewat tombol +, bicara lewat 🎙, " +
                "atau minta aku membuatkan file (Word, Excel, PDF, teks, kode).",
            false
        )
    }

    private fun landscape() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun setKb(on: Boolean) {
        kbOn = on
        kbd.visibility = if (on) View.VISIBLE else View.GONE
        if (on) { menu.visibility = View.GONE; plus.text = "+" }
    }

    /** Dipanggil setiap jendela ini ditampilkan. */
    fun onShow() {
        sub.text = AiClient.label(AiClient.config(prefs))
        kbd.rebuild()
        setKb(kbOn ?: !landscape())
        input.requestFocus()
    }

    /** Dipanggil setiap jendela ini disembunyikan. */
    fun onHide() {
        menu.visibility = View.GONE
        plus.text = "+"
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_BACK) {
            if (e.action == KeyEvent.ACTION_UP) onClose()
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    // ---------- lampiran ----------
    private fun toggleMenu() {
        val show = menu.visibility != View.VISIBLE
        menu.visibility = if (show) View.VISIBLE else View.GONE
        plus.text = if (show) "×" else "+"
    }

    private fun pickWith(mode: String) {
        menu.visibility = View.GONE
        plus.text = "+"
        if (pending.size >= MAX_ATT) { toast("Maksimal $MAX_ATT lampiran"); return }
        onPick(mode)
    }

    /** Dipanggil [AiPickActivity] setelah foto/file selesai dibaca. */
    fun addAttachment(a: AiAttachment) {
        if (pending.size >= MAX_ATT) return
        pending.add(a)
        refreshStrip()
    }

    private fun refreshStrip() {
        strip.removeAllViews()
        stripScroll.visibility = if (pending.isEmpty()) View.GONE else View.VISIBLE
        for (a in pending) {
            val chip = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = shape(Color.argb(60, 255, 255, 255), dp(14))
                setPadding(dp(5), dp(4), dp(4), dp(4))
            }
            if (a.thumb != null) {
                val iv = ImageView(context).apply { setImageBitmap(a.thumb); scaleType = ImageView.ScaleType.CENTER_CROP }
                round(iv, dp(9))
                chip.addView(iv, LinearLayout.LayoutParams(dp(36), dp(36)))
            } else {
                chip.addView(TextView(context).apply { text = "📄"; textSize = 18f; setPadding(dp(4), 0, 0, 0) })
            }
            chip.addView(TextView(context).apply {
                text = a.name; setTextColor(TEXT); textSize = 12f
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(110)
                setPadding(dp(6), 0, dp(6), 0)
            })
            chip.addView(TextView(context).apply {
                text = "✕"; setTextColor(MUTED); textSize = 14f
                setPadding(dp(6), dp(4), dp(6), dp(4))
                setOnClickListener { pending.remove(a); refreshStrip() }
            })
            strip.addView(chip, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(6) })
        }
    }

    // ---------- suara ----------
    // Pengenalan suara dijalankan lewat AiPickActivity (dialog suara Google): saat game ada di depan, Android
    // melarang aplikasi di latar belakang memakai mikrofon, jadi pengenal suara di dalam jendela ini tidak bisa dipakai.
    private fun startMic() {
        if (busy) return
        menu.visibility = View.GONE
        plus.text = "+"
        onPick(AiPickActivity.MODE_MIC)
    }

    /** Hasil ucapan dari [AiPickActivity]: ditambahkan ke kolom ketik. */
    fun speechResult(text: String) {
        val cur = input.text.toString()
        val sep = if (cur.isEmpty() || cur.endsWith(" ") || cur.endsWith("\n")) "" else " "
        input.append(sep + text)
        input.setSelection(input.text.length)
    }

    // ---------- chat ----------
    private fun clearChat() {
        if (busy) return
        history.clear()
        pending.clear()
        refreshStrip()
        list.removeAllViews()
        addBubble("Percakapan baru. Tanyakan apa saja.", false)
    }

    private fun bubbleParams(mine: Boolean) = LinearLayout.LayoutParams(WRAP, WRAP).apply {
        gravity = if (mine) Gravity.END else Gravity.START
        topMargin = dp(4); bottomMargin = dp(4)
    }

    private fun addBubble(text: CharSequence, mine: Boolean): TextView {
        val tv = TextView(context).apply {
            this.text = text
            setTextColor(if (mine) Color.WHITE else TEXT)
            textSize = 14f
            maxWidth = dp(300)
            setTextIsSelectable(true)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = shape(if (mine) BLUE else GRAY, dp(16))
        }
        list.addView(tv, bubbleParams(mine))
        scrollDown()
        return tv
    }

    /** Gelembung pengguna: foto/PDF sebagai gambar kecil, dokumen sebagai nama file, lalu teksnya. */
    private fun addUserBubble(text: String, atts: List<AiAttachment>) {
        if (atts.isEmpty()) { addBubble(text, true); return }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(BLUE, dp(16))
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        for (a in atts) {
            if (a.thumb != null) {
                val iv = ImageView(context).apply { setImageBitmap(a.thumb); scaleType = ImageView.ScaleType.CENTER_CROP }
                round(iv, dp(10))
                box.addView(iv, LinearLayout.LayoutParams(dp(160), dp(110)).apply { bottomMargin = dp(4) })
            } else {
                box.addView(TextView(context).apply {
                    this.text = "📄 ${a.name}"; setTextColor(Color.WHITE); textSize = 13f
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(220)
                    setPadding(dp(4), dp(2), dp(4), dp(4))
                })
            }
        }
        if (text.isNotEmpty()) {
            box.addView(TextView(context).apply {
                this.text = text; setTextColor(Color.WHITE); textSize = 14f; maxWidth = dp(280)
                setTextIsSelectable(true)
                setPadding(dp(4), dp(2), dp(4), dp(2))
            })
        }
        list.addView(box, bubbleParams(true))
        scrollDown()
    }

    private fun scrollDown() { scroll.post { scroll.fullScroll(View.FOCUS_DOWN) } }

    // ---------- jawaban AI: teks, file hasil buatan, tombol salin ----------
    private fun chip(label: String, onTap: () -> Unit) = TextView(context).apply {
        text = label; setTextColor(TEXT); textSize = 12f; gravity = Gravity.CENTER
        maxLines = 1
        setPadding(dp(8), dp(6), dp(8), dp(6))
        background = shape(Color.argb(60, 255, 255, 255), dp(14))
        setOnClickListener { onTap() }
    }

    private fun copy(text: String) {
        if (AiClip.copy(context, text)) {
            if (android.os.Build.VERSION.SDK_INT < 33) toast("Tersalin")
        } else toast("Gagal menyalin")
    }

    /** Ganti gelembung "…" dengan jawaban: teks berformat, kartu file untuk tiap blok [[FILE]], dan tombol Salin. */
    private fun renderReply(placeholder: TextView, reply: String) {
        val parsed = AiFiles.parse(reply)
        // rumus LaTeX diubah jadi teks yang terbaca (mis. 2^{20} jadi 2²⁰)
        val p = AiFiles.Parsed(Latex.convert(parsed.text), parsed.files)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(GRAY, dp(16))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        if (p.text.isNotEmpty()) {
            box.addView(TextView(context).apply {
                text = Md.render(p.text, d)
                setTextColor(TEXT); textSize = 14f
                setTextIsSelectable(true)
            })
        }
        for (f in p.files) {
            box.addView(fileCard(f), LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(8) })
        }
        if (p.text.isNotEmpty()) {
            box.addView(chip("⧉  Salin") { copy(p.text) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(6) })
        }
        if (p.text.isEmpty() && p.files.isEmpty()) {
            box.addView(TextView(context).apply { text = "(jawaban kosong)"; setTextColor(TEXT); textSize = 14f })
        }
        val idx = list.indexOfChild(placeholder)
        if (idx >= 0) {
            list.removeViewAt(idx)
            list.addView(box, idx, replyParams())
        } else list.addView(box, replyParams())
        scrollDown()
    }

    // Jawaban selebar jendela (sisakan sedikit ruang di kanan) supaya teks panjang tidak terpotong sempit.
    private fun replyParams() = LinearLayout.LayoutParams(MATCH, WRAP).apply {
        topMargin = dp(4); bottomMargin = dp(4); rightMargin = dp(28)
    }

    private fun fileCard(f: AiOutFile): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(Color.argb(70, 0, 0, 0), dp(12), Color.argb(50, 255, 255, 255), dp(1))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        card.addView(TextView(context).apply {
            text = "📄  " + f.name; setTextColor(TEXT); textSize = 13.5f; typeface = Typeface.DEFAULT_BOLD
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(270)
        })
        card.addView(TextView(context).apply {
            text = AiFiles.kind(f.name); setTextColor(MUTED); textSize = 11f
            setPadding(0, dp(1), 0, dp(6))
        })
        val acts = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val gap = { LinearLayout.LayoutParams(0, WRAP, 1f).apply { rightMargin = dp(4) } }
        acts.addView(chip("Simpan") { saveFile(f, open = false) }, gap())
        acts.addView(chip("Buka") { saveFile(f, open = true) }, gap())
        acts.addView(chip("Bagikan") { shareFile(f) }, gap())
        acts.addView(chip("Salin") { copy(f.content) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        card.addView(acts, LinearLayout.LayoutParams(MATCH, WRAP))
        return card
    }

    private fun saveFile(f: AiOutFile, open: Boolean) {
        val known = saved[f]
        if (known != null) { afterSave(f, known, open, firstTime = false); return }
        toast("Menyimpan…")
        Thread {
            val r = try { Result.success(AiFiles.save(context.applicationContext, f)) } catch (e: Exception) { Result.failure(e) }
            post {
                val s = r.getOrNull()
                if (s != null) { saved[f] = s; afterSave(f, s, open, firstTime = true) }
                else toast("Gagal menyimpan: " + (r.exceptionOrNull()?.message ?: "kesalahan"))
            }
        }.start()
    }

    private fun afterSave(f: AiOutFile, s: AiFiles.Saved, open: Boolean, firstTime: Boolean) {
        if (!open) {
            toast(if (firstTime) "Tersimpan di " + s.where else "Sudah tersimpan di " + s.where)
            return
        }
        if (AiLaunch.start(context, AiFiles.openIntent(s.uri, f.name))) onClose()
        else toast("Tidak ada aplikasi untuk membuka file ini. Tersimpan di " + s.where)
    }

    private fun shareFile(f: AiOutFile) {
        Thread {
            val r = try { Result.success(AiFiles.cacheUri(context.applicationContext, f)) } catch (e: Exception) { Result.failure(e) }
            post {
                val uri = r.getOrNull()
                if (uri == null) { toast("Gagal menyiapkan file"); return@post }
                if (AiLaunch.start(context, AiFiles.shareIntent(uri, f.name))) onClose()
                else toast("Tidak bisa membuka menu bagikan")
            }
        }.start()
    }


    private fun send() {
        val text = input.text.toString().trim()
        if ((text.isEmpty() && pending.isEmpty()) || busy) return
        val cfg = AiClient.config(prefs)
        if (cfg.key.isEmpty()) {
            addBubble("API key belum diisi. Buka aplikasi Asistive touch MOD, lalu menu Pengaturan AI.", false)
            return
        }
        menu.visibility = View.GONE
        plus.text = "+"
        val atts = pending.toList()
        pending.clear()
        refreshStrip()
        input.setText("")
        kbd.reset()
        addUserBubble(text, atts)

        // isi dokumen disisipkan sebagai teks; gambar dan halaman PDF dikirim sebagai gambar
        val sb = StringBuilder()
        for (a in atts) {
            a.note?.let { sb.append(it).append("\n\n") }
            a.text?.let { sb.append("[File: ${a.name}]\n").append(it).append("\n[Akhir file]\n\n") }
        }
        val ask = text.ifEmpty { "Jelaskan atau rangkum lampiran ini." }
        val prompt = sb.append(ask).toString()
        val images = atts.flatMap { it.images }

        history.add(AiClient.Msg("user", prompt, images))
        while (history.size > MAX_HISTORY) history.removeAt(0)
        val pendingBubble = addBubble("…", false)
        busy = true
        val snapshot = history.toList()
        Thread {
            var ok = true
            val reply = try {
                AiClient.chat(cfg, snapshot)
            } catch (e: Exception) {
                ok = false
                e.message ?: e.javaClass.simpleName
            }
            post {
                busy = false
                if (ok) renderReply(pendingBubble, reply) else pendingBubble.text = reply
                if (ok) {
                    history.add(AiClient.Msg("assistant", reply))
                } else if (history.isNotEmpty()) {
                    history.removeAt(history.size - 1) // buang pertanyaan yang gagal agar urutan peran tetap benar
                }
                scrollDown()
            }
        }.start()
    }
}
