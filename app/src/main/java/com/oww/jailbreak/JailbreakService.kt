package com.oww.jailbreak

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder

/**
 * 越狱期间的前台服务。
 *
 * 手表只有 860MB 内存，越狱过程中 App 经常被 lmkd 当作缓存进程杀掉，
 * 表现为「卡在某一步」且日志不再更新。前台服务把进程优先级提到
 * FOREGROUND（oom_adj 接近 0），能显著降低被杀的概率。
 */
class JailbreakService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIFY_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_NOT_STICKY
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "越狱进行中", NotificationManager.IMPORTANCE_LOW),
            )
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("OWW 越狱")
            .setContentText("越狱进行中，请勿关闭屏幕")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "jailbreak"
        private const val NOTIFY_ID = 1001

        fun start(ctx: Context) {
            runCatching {
                ctx.startForegroundService(Intent(ctx, JailbreakService::class.java))
            }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, JailbreakService::class.java)) }
        }
    }
}
