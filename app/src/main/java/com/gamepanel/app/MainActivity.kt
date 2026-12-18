package com.gamepanel.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.AppOpsManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku

/** Latar gelap dengan dua cahaya lembut yang melayang pelan, dasar efek Liquid Glass. */
private class GlowBackground(ctx: android.content.Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private val anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 9000
        repeatMode = android.animation.ValueAnimator.REVERSE
        repeatCount = android.animation.ValueAnimator.INFINITE
        interpolator = android.view.animation.AccelerateDecelerateInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (!anim.isStarted) anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }
    override fun onDraw(c: Canvas) {
        c.drawColor(Color.parseColor("#10151C"))
        val w = width.toFloat(); val h = height.toFloat()
        fun glow(cx: Float, cy: Float, r: Float, color: Int) {
            paint.shader = RadialGradient(cx, cy, r, color, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, paint)
        }
        glow(w * 0.92f - phase * w * 0.08f, h * 0.04f + phase * h * 0.03f, w * 0.75f, Color.parseColor("#805EB2D6"))
        glow(w * 0.05f + phase * w * 0.06f, h * 0.96f - phase * h * 0.03f, w * 0.65f, Color.parseColor("#59D6A45E"))
        paint.shader = null
    }
}

class MainActivity : Activity() {
    private val pills = mutableMapOf<String, TextView>()
    private val dots = mutableMapOf<String, View>()
    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { _, _ ->
        runOnUiThread { refreshStatus() }
    }
    private val d get() = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    private fun glass(radius: Int = 22): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(Color.parseColor("#2EFFFFFF"), Color.parseColor("#14FFFFFF"))
    ).apply {
        cornerRadius = radius * d
        setStroke(maxOf(1, dp(1)), Color.parseColor("#38FFFFFF"))
    }

    private fun pressMotion(v: View) {
        v.setOnTouchListener { view, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(110).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(320)
                        .setInterpolator(OvershootInterpolator(2.2f)).start()
            }
            false
        }
    }

    private fun entrance(v: View, index: Int) {
        v.alpha = 0f
        v.translationY = 26f * d
        v.animate().alpha(1f).translationY(0f).setStartDelay(60L + index * 70L)
            .setDuration(560).setInterpolator(OvershootInterpolator(1.1f)).start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("game_panel", MODE_PRIVATE)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(30), dp(22), dp(30))
        }
        var step = 0
        fun add(v: View, top: Int = 0): View {
            col.addView(v, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(top) })
            entrance(v, step++)
            return v
        }

        add(TextView(this).apply {
            text = "Asistive touch"; textSize = 27f; setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = -0.01f
        })
        add(TextView(this).apply {
            text = "Menu cepat melayang buat HP kamu"; textSize = 13.5f
            setTextColor(Color.parseColor("#A8FFFFFF"))
        }, 5)

        // Kartu status izin
        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glass(); elevation = 10f * d
            setPadding(dp(18), dp(6), dp(18), dp(6))
        }
        fun statusRow(key: String, label: String, last: Boolean = false) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(11), 0, dp(11))
            }
            val dot = View(this).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#FFC456")) }
            }
            row.addView(dot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { rightMargin = dp(10) })
            row.addView(TextView(this).apply {
                text = label; textSize = 13.5f; setTextColor(Color.WHITE)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val pill = TextView(this).apply {
                textSize = 11.5f; gravity = Gravity.CENTER
                setPadding(dp(11), dp(3), dp(11), dp(3))
            }
            row.addView(pill)
            dots[key] = dot; pills[key] = pill
            statusCard.addView(row)
            if (!last) statusCard.addView(View(this).apply {
                setBackgroundColor(Color.parseColor("#1AFFFFFF"))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, dp(1))))
        }
        statusRow("overlay", "Tampil di atas aplikasi")
        statusRow("notif", "Notifikasi")
        statusRow("record", "Rekam layar")
        statusRow("shizuku", "Shizuku")
        statusRow("root", "Cek izin root", last = true)
        add(statusCard, 20)

        // Tombol utama pil kaca biru dengan kilau menyapu
        val startWrap = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#E6409CFF"), Color.parseColor("#E61464DC"))
            ).apply {
                cornerRadius = 999f * d
                setStroke(maxOf(1, dp(1)), Color.parseColor("#66FFFFFF"))
            }
            elevation = 14f * d
            isClickable = true
            setOnClickListener { start() }
        }
        startWrap.addView(TextView(this).apply {
            text = "Mulai"; textSize = 15.5f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, dp(0), 0, dp(0))
            gravity = Gravity.CENTER
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))
        val shine = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.TRANSPARENT, Color.parseColor("#59FFFFFF"), Color.TRANSPARENT)
            )
            rotation = 18f
        }
        startWrap.addView(shine, FrameLayout.LayoutParams(dp(90), dp(72)).apply {
            gravity = Gravity.CENTER_VERTICAL; leftMargin = -dp(110)
        })
        shine.animate().translationX(dp(560).toFloat()).setStartDelay(900).setDuration(1400)
            .setInterpolator(DecelerateInterpolator()).withEndAction {
                shine.translationX = 0f
                shine.animate().translationX(dp(560).toFloat()).setStartDelay(2600).setDuration(1400)
                    .setInterpolator(DecelerateInterpolator()).start()
            }.start()
        pressMotion(startWrap)
        add(startWrap, 16)

        add(TextView(this).apply {
            text = "Berhenti"; textSize = 13.5f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#9EFFFFFF"))
            setPadding(0, dp(9), 0, dp(9)); isClickable = true
            setOnClickListener {
                prefs.edit().putBoolean("service_active", false).apply()
                startService(Intent(this@MainActivity, OverlayService::class.java).setAction(OverlayService.ACTION_STOP))
                Toast.makeText(this@MainActivity, "Asistive touch berhenti", Toast.LENGTH_SHORT).show()
            }
        }, 4)

        fun sectionLabel(text: String) = add(TextView(this).apply {
            this.text = text; textSize = 12f; setTextColor(Color.parseColor("#8CFFFFFF"))
            setPadding(dp(8), 0, 0, 0)
        }, 16)

        sectionLabel("Setelah reboot")
        val toggleCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = glass(); elevation = 10f * d
            setPadding(dp(18), dp(13), dp(14), dp(13))
        }
        val toggleTexts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        toggleTexts.addView(TextView(this).apply {
            text = "Nyala lagi otomatis"; textSize = 13.5f; setTextColor(Color.WHITE)
        })
        toggleTexts.addView(TextView(this).apply {
            text = "Kalau sebelumnya lagi aktif"; textSize = 11.5f
            setTextColor(Color.parseColor("#94FFFFFF"))
        })
        toggleCard.addView(toggleTexts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        toggleCard.addView(Switch(this).apply {
            isChecked = prefs.getBoolean("auto_restart", true)
            showText = false
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.parseColor("#34C759"), Color.parseColor("#4DFFFFFF"))
            )
            setOnCheckedChangeListener { _, on ->
                prefs.edit().putBoolean("auto_restart", on).apply()
            }
        })
        add(toggleCard, 7)

        sectionLabel("Izin dan pengaturan")
        val menuCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glass(); elevation = 10f * d
            setPadding(dp(18), dp(6), dp(18), dp(6))
        }
        val pkg = Uri.parse("package:$packageName")
        fun menuRow(label: String, last: Boolean = false, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(13), 0, dp(13)); isClickable = true
                setOnClickListener { onClick() }
            }
            row.addView(TextView(this).apply {
                text = label; textSize = 13.5f; setTextColor(Color.WHITE)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(this).apply {
                text = "›"; textSize = 17f; setTextColor(Color.parseColor("#66FFFFFF"))
            })
            pressMotion(row)
            menuCard.addView(row)
            if (!last) menuCard.addView(View(this).apply {
                setBackgroundColor(Color.parseColor("#1AFFFFFF"))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, dp(1))))
        }
        menuRow("Izin tampil di atas aplikasi") { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)) }
        menuRow("Izin notifikasi") {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            else Toast.makeText(this, "Izin notifikasi sudah aktif", Toast.LENGTH_SHORT).show()
        }
        menuRow("Izin rekam layar") { requestRecordPermission() }
        menuRow("Izin ubah setelan sistem") { startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, pkg)) }
        menuRow("Izin Shizuku") { requestShizuku() }
        menuRow("Cek izin root") { openRootManager() }
        menuRow("Pengaturan AI", last = true) { aiDialog() }
        add(menuCard, 7)

        val root = FrameLayout(this)
        root.addView(GlowBackground(this), FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(ScrollView(this).apply {
            isFillViewport = true
            addView(col)
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        try { Shizuku.addRequestPermissionResultListener(shizukuListener) } catch (e: Throwable) {}
    }

    override fun onResume() { super.onResume(); refreshStatus() }

    override fun onDestroy() {
        try { Shizuku.removeRequestPermissionResultListener(shizukuListener) } catch (e: Throwable) {}
        super.onDestroy()
    }

    // Manajer root yang dikenal, dicari berurutan.
    private fun rootManagerIntent(): Intent? {
        val managers = listOf(
            "com.rifsxd.ksunext",   // KernelSU-Next
            "me.weishu.kernelsu",   // KernelSU
            "com.topjohnwu.magisk", // Magisk
            "me.bmax.apatch"        // APatch
        )
        for (m in managers) {
            val i = packageManager.getLaunchIntentForPackage(m)
            if (i != null) return i
        }
        return null
    }

    private fun openRootManager() {
        val i = rootManagerIntent()
        if (i != null) startActivity(i)
        else Toast.makeText(this, "root tidak tersedia", Toast.LENGTH_SHORT).show()
    }

    // Pengaturan mesin chat untuk tombol AI. Disimpan di penyimpanan pribadi aplikasi, dibaca langsung oleh panel.
    private fun aiDialog() {
        val prefs = getSharedPreferences("game_panel", MODE_PRIVATE)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val spin = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, AiClient.NAMES)
            setSelection(AiClient.PROVIDERS.indexOf(AiClient.currentProvider(prefs)))
        }
        val key = EditText(this).apply {
            hint = "API key"
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val model = EditText(this).apply { setSingleLine() }
        val keys = AiClient.PROVIDERS.associateWith { AiClient.savedKey(prefs, it) }.toMutableMap()
        val models = AiClient.PROVIDERS.associateWith { AiClient.savedModel(prefs, it) }.toMutableMap()
        var shown = spin.selectedItemPosition
        fun load(i: Int) {
            val p = AiClient.PROVIDERS[i]
            key.setText(keys[p])
            model.setText(models[p])
            model.hint = "Model (kosong = ${AiClient.defaultModel(p)})"
        }
        load(shown)
        spin.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (pos == shown) return
                val old = AiClient.PROVIDERS[shown]
                keys[old] = key.text.toString().trim()
                models[old] = model.text.toString().trim()
                shown = pos
                load(pos)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        box.addView(spin)
        box.addView(key)
        box.addView(model)
        AlertDialog.Builder(this)
            .setTitle("Pengaturan AI")
            .setView(box)
            .setPositiveButton("Simpan") { _, _ ->
                val cur = AiClient.PROVIDERS[shown]
                keys[cur] = key.text.toString().trim()
                models[cur] = model.text.toString().trim()
                val e = prefs.edit().putString("ai_provider", cur)
                for (p in AiClient.PROVIDERS) {
                    e.putString(AiClient.keyPref(p), keys[p] ?: "")
                    e.putString(AiClient.modelPref(p), models[p] ?: "")
                }
                e.apply()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun start() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Beri izin tampil di atas aplikasi dulu", Toast.LENGTH_SHORT).show()
            return
        }
        getSharedPreferences("game_panel", MODE_PRIVATE).edit().putBoolean("service_active", true).apply()
        startForegroundService(Intent(this, OverlayService::class.java))
        moveTaskToBack(true)
    }

    private fun requestShizuku() {
        try {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED)
                Shizuku.requestPermission(1001)
            else if (!Shizuku.pingBinder())
                Toast.makeText(this, "Shizuku tidak jalan", Toast.LENGTH_SHORT).show()
        } catch (e: Throwable) {}
        refreshStatus()
    }

    // Izin mikrofon (untuk rekam suara) + lewati dialog "Bagikan layar" lewat appops (butuh Root/Shizuku)
    private fun requestRecordPermission() {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
        Thread {
            val s = ShellProvider.openRoot() ?: if (ShellProvider.shizukuReady()) ShellProvider.openShizuku() else null
            if (s != null) {
                s.run("appops set $packageName PROJECT_MEDIA allow; cmd appops set $packageName PROJECT_MEDIA allow")
                s.close()
            } else runOnUiThread {
                Toast.makeText(this, "Tanpa Root/Shizuku, dialog Bagikan layar tetap muncul tiap rekam", Toast.LENGTH_LONG).show()
            }
            runOnUiThread { refreshStatus() }
        }.start()
    }

    private fun projectionAllowed(): Boolean = try {
        val ao = getSystemService(APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= 29) ao.unsafeCheckOpNoThrow("android:project_media", android.os.Process.myUid(), packageName)
        else @Suppress("DEPRECATION") ao.checkOpNoThrow("android:project_media", android.os.Process.myUid(), packageName)
        mode == AppOpsManager.MODE_ALLOWED
    } catch (e: Throwable) { false }

    private fun setPill(key: String, ok: Boolean, okText: String = "Siap", noText: String = "Belum") {
        val pill = pills[key] ?: return
        val dot = dots[key]
        pill.text = if (ok) okText else noText
        pill.setTextColor(Color.parseColor(if (ok) "#9FE8AB" else "#FFD27A"))
        pill.background = GradientDrawable().apply {
            cornerRadius = 999f * d
            setColor(Color.parseColor(if (ok) "#297ED98D" else "#24FFC456"))
            setStroke(maxOf(1, dp(1)), Color.parseColor(if (ok) "#4D7ED98D" else "#4DFFC456"))
        }
        (dot?.background as? GradientDrawable)?.setColor(
            Color.parseColor(if (ok) "#7ED98D" else "#FFC456"))
    }

    @Volatile private var rootChecking = false
    private fun checkRootStatus() {
        if (rootChecking) return
        rootChecking = true
        Thread {
            val s = ShellProvider.openRoot()
            val ok = s != null
            s?.close()
            runOnUiThread { setPill("root", ok || rootManagerIntent() != null) }
            rootChecking = false
        }.start()
    }

    private fun refreshStatus() {
        if (pills.isEmpty()) return
        setPill("overlay", Settings.canDrawOverlays(this))
        setPill("notif", Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
        setPill("record",
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED && projectionAllowed())
        val shizukuOk = try {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (e: Throwable) { false }
        setPill("shizuku", shizukuOk)
        checkRootStatus()
    }
}
