package net.yanmaani.snatchlock.receivers

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

class AdminReceiver : DeviceAdminReceiver() {
    // force-lock only; SPEC v1.0 §2.
}
