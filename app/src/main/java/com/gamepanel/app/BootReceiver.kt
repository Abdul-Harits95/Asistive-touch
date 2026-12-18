package com.gamepanel.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * Habis reboot (atau aplikasi diperbarui), Asistive touch nyala lagi sendiri
 * kalau saklar "Nyala lagi otomatis" aktif dan sebelumnya memang lagi jalan.
 * Kalau pengguna menekan Berhenti sebelum reboot, tetap mati.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = context.getSharedPreferences("game_panel", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("auto_restart", true)) return
        if (!prefs.getBoolean("service_active", false)) return
        if (!Settings.canDrawOverlays(context)) return
        try {
            context.startForegroundService(Intent(context, OverlayService::class.java))
        } catch (e: Throwable) {
            // Sistem menolak start dari latar: pengguna bisa menyalakan manual dari aplikasi.
        }
    }
}
