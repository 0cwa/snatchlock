package net.yanmaani.snatchlock

import android.app.Service
import android.content.Intent
import android.os.IBinder

class LockService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}
