package com.example.adhdtasktracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.app.PendingIntent

import android.os.Build

/**
 * A [BroadcastReceiver] that handles scheduled task alarms.
 *
 * This component is registered in the Android Manifest and is triggered by the system
 * [android.app.AlarmManager] even when the application is not actively running in the foreground.
 * It provides a background-stable way to ensure users receive their task reminders.
 *
 * Responsibilities:
 * - Receiving the alarm intent from the system.
 * - Checking for necessary notification permissions (Android 13+).
 * - Posting a high-priority notification to the user.
 */
class AlarmReceiver : BroadcastReceiver() {
    
    /**
     * Called when the [BroadcastReceiver] is receiving an [Intent] broadcast from the [android.app.AlarmManager].
     *
     * @param context The Context in which the receiver is running.
     * @param intent The Intent being received, containing the `ALARM_LABEL` and `ALARM_ID` extras.
     */
    override fun onReceive(context: Context, intent: Intent) {
        // Extract the user-defined label and ID passed from the WebView bridge
        val label = intent.getStringExtra("ALARM_LABEL") ?: "Task Reminder"
        val alarmId = intent.getIntExtra("ALARM_ID", 1001)

        // Android 13+ (API 33) Runtime Permission Check for Notifications
        val hasNotificationPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true // Notification permission is granted by default on API < 33
        }

        if (hasNotificationPermission) {
            
            // Create a PendingIntent to open MainActivity when the user taps the notification
            val notificationIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val contentIntent = PendingIntent.getActivity(
                context,
                0,
                notificationIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // Build the Notification object
            val builder = NotificationCompat.Builder(context, "ADHD_ALARM_CHANNEL")
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm) // System alarm icon
                .setContentTitle("ADHD Task Tracker")
                .setContentText("Time for: $label")
                .setPriority(NotificationCompat.PRIORITY_HIGH) // Pops up on screen (Heads-up notification)
                .setContentIntent(contentIntent) // Opens the app upon touch interaction
                .setAutoCancel(true) // Dismisses notification when the user taps it

            // Issue the notification via system manager
            with(NotificationManagerCompat.from(context)) {
                // Using the unique alarmId ensures notifications for different tasks coexist
                notify(alarmId, builder.build())
            }
        }
    }
}
