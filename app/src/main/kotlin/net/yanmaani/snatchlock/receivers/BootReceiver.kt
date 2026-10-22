package net.yanmaani.snatchlock.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // SPEC v1.0 §4.2: start the foreground service on boot.
    }
}
