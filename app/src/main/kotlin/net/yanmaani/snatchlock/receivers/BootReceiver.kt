package net.yanmaani.snatchlock.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import net.yanmaani.snatchlock.LockService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!context.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("onboarded", false)) return
        context.startForegroundService(Intent(context, LockService::class.java))
    }
}
