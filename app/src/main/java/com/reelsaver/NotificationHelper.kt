package com.reelsaver

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object NotificationHelper {
    private const val CHANNEL_ID = "reel_saver_downloads"

    fun ensureChannel(ctx: Context) {
        val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Downloads",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifications when Reels or photos finish saving"
            }
            manager.createNotificationChannel(channel)
        }
    }

    fun hasPermission(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            ctx,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun notifyComplete(ctx: Context, count: Int, firstUri: Uri?, isVideo: Boolean, isAudio: Boolean = false) {
        if (!AppStorage.getNotificationsEnabled(ctx)) return
        if (!hasPermission(ctx)) return
        ensureChannel(ctx)

        val mime = when {
            isAudio -> "audio/*"
            isVideo -> "video/*"
            else -> "image/*"
        }
        val viewIntent = if (firstUri != null) {
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(firstUri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            Intent(ctx, MainActivity::class.java)
        }

        val pendingIntent = PendingIntent.getActivity(
            ctx,
            System.currentTimeMillis().toInt(),
            viewIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when {
            isAudio -> "Audio saved to Music"
            count == 1 -> "Saved to Gallery"
            else -> "Saved $count items to Gallery"
        }
        val body = when {
            isAudio -> "Tap to play your extracted M4A audio."
            count == 1 -> "Tap to open your ${if (isVideo) "video" else "photo"}."
            else -> "Tap to view your saved media."
        }

        val notification = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        runCatching {
            NotificationManagerCompat.from(ctx).notify(
                (System.currentTimeMillis() and 0x7FFFFFFF).toInt(),
                notification
            )
        }
    }
}
