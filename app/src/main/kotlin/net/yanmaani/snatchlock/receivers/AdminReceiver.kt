package net.yanmaani.snatchlock.receivers

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

class AdminReceiver : DeviceAdminReceiver() {
    override fun onDisabled(context: Context, intent: Intent) {
        context.stopService(Intent(context, net.yanmaani.snatchlock.LockService::class.java))
    }
}
