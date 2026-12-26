package io.github.henrikuayezee.grab

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class GrabApp : Application() {

    companion object {
        const val CHANNEL_SAVES = "saves"
        const val CHANNEL_PROBLEMS = "problems"
    }

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(CHANNEL_SAVES, getString(R.string.channel_saves), NotificationManager.IMPORTANCE_LOW)
            .apply { description = getString(R.string.channel_saves_desc) }
        // Its own channel, one step louder: a save that failed after its sheet was closed is easy to miss.
        val problems = NotificationChannel(CHANNEL_PROBLEMS, getString(R.string.channel_problems), NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = getString(R.string.channel_problems_desc) }
        getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(channel, problems))
    }
}
