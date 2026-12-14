package com.gamepanel.app

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import kotlin.math.roundToInt

/** Salin & tempel lewat clipboard sistem. */
object AiClip {
    fun copy(ctx: Context, text: String): Boolean = try {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AI", text))
        true
    } catch (e: Exception) {
        false
    }

    /** Null kalau clipboard kosong atau tidak bisa dibaca (Android membatasi baca clipboard saat jendela tidak fokus). */
    fun paste(ctx: Context): String? = try {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        if (clip == null || clip.itemCount == 0) null else clip.getItemAt(0).coerceToText(ctx)?.toString()
    } catch (e: Exception) {
        null
    }
}

/**
 * Keyboard bawaan untuk jendela AI, jadi keyboard HP tidak perlu muncul. Ada huruf, angka, simbol,
 * tombol mikrofon, dan baris alat: Tempel, Salin, Potong, Pilih semua, geser kursor, sembunyikan.
 * Tombol tidak mengambil fokus, jadi kursor dan seleksi di kolom ketik tetap.
 */
class AiKeyboard(
    ctx: Context,
    private val target: EditText,
    private val onMic: () -> Unit,
    private val onHide: () -> Unit
) : LinearLayout(ctx) {

    private enum class Page { LETTERS, NUMBERS, SYMBOLS }
    private enum class Shift { OFF, ONCE, LOCK }

    private companion object {
        val TEXT = Color.parseColor("#F2F2F7")
        val BLUE = Color.parseColor("#0A84FF")
        val KEY = Color.argb(70, 255, 255, 255)
        val KEY_SPECIAL = Color.argb(115, 255, 255, 255)
        val KEY_DOWN = Color.argb(170, 255, 255, 255)
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val TOOLS = "tools"
    }

    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).roundToInt()

    private var page = Page.LETTERS
    private var shift = Shift.ONCE
    private var keyH = dp(42)
    private var small = false

    private val repeat = object : Runnable {
        override fun run() {
            backspace()
            postDelayed(this, 55)
        }
    }

    init {
        orientation = LinearLayout.VERTICAL
        rebuild()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(repeat)
        super.onDetachedFromWindow()
    }

    /** Kembali ke huruf dengan awalan kapital (dipanggil setelah pesan terkirim). */
    fun reset() {
        page = Page.LETTERS
        shift = Shift.ONCE
        rebuild()
    }

    /** Susun ulang tombol; ukuran mengikuti orientasi layar saat ini. */
    fun rebuild() {
        removeCallbacks(repeat)
        small = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        keyH = if (small) dp(32) else dp(42)
        removeAllViews()
        addView(toolbar(), LinearLayout.LayoutParams(MATCH, if (small) dp(30) else dp(34)))
        when (page) {
            Page.LETTERS -> {
                addRow(*letters("qwertyuiop").toTypedArray())
                addRow(spacer(0.5f), *letters("asdfghjkl").toTypedArray(), spacer(0.5f))
                addRow(shiftKey(), *letters("zxcvbnm").toTypedArray(), backKey())
                addRow(*bottomRow("123") { go(Page.NUMBERS) })
            }
            Page.NUMBERS -> {
                addRow(*symbols("1234567890", 1f).toTypedArray())
                addRow(*symbols("-/:;()$&@\"", 1f).toTypedArray())
                addRow(key("#+=", 1.5f, KEY_SPECIAL, 13f) { go(Page.SYMBOLS) }, *symbols(".,?!'", 1.4f).toTypedArray(), backKey())
                addRow(*bottomRow("ABC") { go(Page.LETTERS) })
            }
            Page.SYMBOLS -> {
                addRow(*symbols("[]{}#%^*+=", 1f).toTypedArray())
                addRow(*symbols("_\\|~<>€£¥•", 1f).toTypedArray())
                addRow(key("123", 1.5f, KEY_SPECIAL, 13f) { go(Page.NUMBERS) }, *symbols(".,?!'", 1.4f).toTypedArray(), backKey())
                addRow(*bottomRow("ABC") { go(Page.LETTERS) })
            }
        }
    }

    // ---------- tombol ----------
    private fun addRow(vararg views: View) {
        val r = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        for (v in views) r.addView(v)
        addView(r, LinearLayout.LayoutParams(MATCH, keyH))
    }

    private fun spacer(w: Float) = View(context).apply { layoutParams = LinearLayout.LayoutParams(0, MATCH, w) }

    private fun rect(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(8).toFloat() }

    private fun keyBg(fill: Int) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), rect(KEY_DOWN))
        addState(intArrayOf(), rect(fill))
    }

    private fun key(label: String, w: Float, fill: Int, size: Float, tap: (() -> Unit)?): TextView =
        TextView(context).apply {
            text = label
            setTextColor(TEXT)
            textSize = size
            gravity = Gravity.CENTER
            isFocusable = false
            background = keyBg(fill)
            layoutParams = LinearLayout.LayoutParams(0, MATCH, w).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
            if (tap != null) setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                tap()
            }
        }

    private fun letters(chars: String): List<View> = chars.map { c ->
        val label = if (shift != Shift.OFF) c.toString().uppercase(Locale.getDefault()) else c.toString()
        key(label, 1f, KEY, 18f) {
            type(label)
            if (shift == Shift.ONCE) { shift = Shift.OFF; rebuild() }
        }
    }

    private fun symbols(chars: String, w: Float): List<View> = chars.map { c ->
        key(c.toString(), w, KEY, 17f) { type(c.toString()) }
    }

    private fun shiftKey(): View {
        val fill = when (shift) { Shift.OFF -> KEY_SPECIAL; Shift.ONCE -> Color.argb(150, 10, 132, 255); Shift.LOCK -> BLUE }
        return key("⇧", 1.5f, fill, 18f) {
            shift = when (shift) { Shift.OFF -> Shift.ONCE; Shift.ONCE -> Shift.LOCK; Shift.LOCK -> Shift.OFF }
            rebuild()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun backKey(): View {
        val k = key("⌫", 1.5f, KEY_SPECIAL, 18f, null)
        k.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    backspace()
                    postDelayed(repeat, 380)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    removeCallbacks(repeat)
                }
            }
            true
        }
        return k
    }

    private fun bottomRow(switchLabel: String, switchTo: () -> Unit): Array<View> = arrayOf(
        key(switchLabel, 1.5f, KEY_SPECIAL, 13f) { switchTo() },
        key(",", 1f, KEY, 17f) { type(",") },
        key("🎙", 1f, KEY_SPECIAL, 16f) { onMic() },
        key("spasi", 3.5f, KEY, 13f) { typeSpace() },
        key(".", 1f, KEY, 17f) { type(".") },
        key("↵", 2f, KEY_SPECIAL, 18f) { typeEnter() }
    )

    private fun toolbar(): LinearLayout {
        val r = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; tag = TOOLS }
        fun t(label: String, w: Float, f: () -> Unit) = r.addView(key(label, w, KEY_SPECIAL, 12f, f))
        t("Tempel", 1.5f) { paste() }
        t("Salin", 1.3f) { copySelection(false) }
        t("Potong", 1.4f) { copySelection(true) }
        t("Semua", 1.3f) { target.selectAll() }
        t("◀", 0.9f) { move(-1) }
        t("▶", 0.9f) { move(1) }
        t("▼", 0.9f) { onHide() }
        return r
    }

    private fun go(p: Page) {
        page = p
        rebuild()
    }

    // ---------- operasi teks ----------
    private fun sel(): Pair<Int, Int> {
        val len = target.text.length
        var a = target.selectionStart
        var b = target.selectionEnd
        if (a < 0) a = len
        if (b < 0) b = len
        return minOf(a, b) to maxOf(a, b)
    }

    private fun type(s: String) {
        val (a, b) = sel()
        target.text.replace(a, b, s)
        target.setSelection((a + s.length).coerceAtMost(target.text.length))
    }

    private fun typeSpace() {
        val (a, _) = sel()
        val before = if (a > 0) target.text[a - 1] else ' '
        type(" ")
        if (page == Page.LETTERS && shift == Shift.OFF && (before == '.' || before == '!' || before == '?')) {
            shift = Shift.ONCE
            rebuild()
        }
    }

    private fun typeEnter() {
        type("\n")
        if (page == Page.LETTERS && shift == Shift.OFF) {
            shift = Shift.ONCE
            rebuild()
        }
    }

    private fun backspace() {
        val (a, b) = sel()
        if (a != b) {
            target.text.delete(a, b)
            target.setSelection(a)
        } else if (a > 0) {
            val n = Character.charCount(Character.codePointBefore(target.text, a))
            target.text.delete(a - n, a)
            target.setSelection(a - n)
        }
    }

    private fun move(dir: Int) {
        val (a, b) = sel()
        val p = if (a != b) (if (dir < 0) a else b) else a + dir
        target.setSelection(p.coerceIn(0, target.text.length))
    }

    private fun paste() {
        val t = AiClip.paste(context)
        if (t.isNullOrEmpty()) { toast("Clipboard kosong"); return }
        type(t.take(20000))
    }

    private fun copySelection(cut: Boolean) {
        val (a, b) = sel()
        val full = target.text.toString()
        val s = if (a != b) full.substring(a, b) else full
        if (s.isEmpty()) { toast("Tidak ada teks"); return }
        if (!AiClip.copy(context, s)) { toast("Gagal menyalin"); return }
        if (cut) {
            if (a != b) {
                target.text.delete(a, b)
                target.setSelection(a)
            } else target.setText("")
        }
        // Android 13+ sudah menampilkan pemberitahuan salin sendiri
        if (Build.VERSION.SDK_INT < 33) toast(if (cut) "Dipotong" else "Tersalin")
    }

    private fun toast(s: String) = Toast.makeText(context.applicationContext, s, Toast.LENGTH_SHORT).show()
}
