package com.qingji.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.qingji.app.data.AppDb
import com.qingji.app.data.Prefs
import com.qingji.app.data.Repo
import com.qingji.app.util.Trace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(this)
        repo = Repo(AppDb.build(this).txDao())
        Trace.init(this)
        ensureChannels()
    }

    private fun ensureChannels() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val quiet = NotificationChannel(
            CHANNEL_QUIET,
            "悬浮球运行状态",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        val alert = NotificationChannel(
            CHANNEL_ALERT,
            "记账提醒",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(quiet)
        nm.createNotificationChannel(alert)
    }

    companion object {
        const val CHANNEL_QUIET = "jiji_service"
        const val CHANNEL_ALERT = "jiji_alert"

        lateinit var instance: App
            private set
        lateinit var prefs: Prefs
            private set
        lateinit var repo: Repo
            private set

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun save(tx: com.qingji.app.data.Tx, onDone: (Long) -> Unit = {}) {
            scope.launch {
                val id = repo.add(tx)
                onDone(id)
            }
        }
    }
}
