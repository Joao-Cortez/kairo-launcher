package app.olauncher.guard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class GuardBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Guard.onLauncherResume(context)
        }
    }
}
