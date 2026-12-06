package io.github.henrikuayezee.grab

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class GrabApp : Application() {

    companion object {
        const val CHANNEL_SAVES = "saves"
    }

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(CHANNEL_SAVES, getString(R.string.channel_saves), NotificationManager.IMPORTANCE_LOW)
            .apply { description = getString(R.string.channel_saves_desc) }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}
