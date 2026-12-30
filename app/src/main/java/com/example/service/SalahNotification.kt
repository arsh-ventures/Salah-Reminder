package com.example.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.receiver.PrayerTrackingReceiver

/** The icon, colour and tap action shared by every notification of the app. */
internal fun salahNotification(context: Context, channelId: String): NotificationCompat.Builder {
    val openApp = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    return NotificationCompat.Builder(context, channelId)
        // Android draws the status bar icon in one colour, from the shape only. The large icon keeps the real logo.
        .setSmallIcon(R.drawable.ic_notification)
        .setLargeIcon(logoBitmap(context))
        .setColor(ContextCompat.getColor(context, R.color.brand_green))
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setContentIntent(openApp)
}

/** The centre of the logo; its wide empty border would make the mosque tiny. */
private fun logoBitmap(context: Context): Bitmap? {
    val options = BitmapFactory.Options().apply {
        inSampleSize = 2
        inScaled = false
    }
    val logo = BitmapFactory.decodeResource(context.resources, R.drawable.ic_app_logo, options) ?: return null
    val size = logo.width * 6 / 10
    return Bitmap.createBitmap(logo, (logo.width - size) / 2, (logo.height - size) / 2, size, size)
}

/** True when the user or Android turned off the notifications of the app, or of the azaan or the tracker alone. */
fun areNotificationsBlocked(context: Context): Boolean {
    val manager = NotificationManagerCompat.from(context)
    return !manager.areNotificationsEnabled() ||
        listOf(AzaanPlaybackService.CHANNEL_ID, PrayerTrackingReceiver.CHANNEL_ID).any {
            manager.getNotificationChannelCompat(it)?.importance == NotificationManagerCompat.IMPORTANCE_NONE
        }
}
